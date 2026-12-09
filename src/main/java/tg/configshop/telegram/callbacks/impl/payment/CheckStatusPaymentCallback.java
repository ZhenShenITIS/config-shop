package tg.configshop.telegram.callbacks.impl.payment;

import lombok.RequiredArgsConstructor;
import tg.configshop.telegram.TelegramUserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.constants.PaymentResult;
import tg.configshop.dto.PaymentContext;
import tg.configshop.repositories.UserStateRepository;
import tg.configshop.services.PaymentService;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.message_body.TopUpMessage;

import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class CheckStatusPaymentCallback implements Callback {
    private final TelegramUserService userService;
    public static final String PAYLOAD_SEPARATOR = ":";
    private final PaymentService paymentService;
    private final UserStateRepository stateRepository;

    private final long DELAY_BETWEEN_CHECKS = 30_000;

    @Override
    public CallbackName getCallback() {
        return CallbackName.CHECK_STATUS_PAYMENT;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        long userId = callbackQuery.getFrom().getId();
        String callbackId = callbackQuery.getId();
        long now = System.currentTimeMillis();
        PaymentContext paymentContext = stateRepository.getPaymentContext(userId);
        if (paymentContext != null && !(now - DELAY_BETWEEN_CHECKS > paymentContext.lastCheckTime())) {
            answerQuery(callbackId, MessageText.PROCESSING_PAY.getMessageText(), telegramClient);
            log.info("Requests for payment status updates are too frequent. UserId: {}", userId);
            return;
        }
        stateRepository.putPaymentContext(userId, new PaymentContext(paymentContext == null ? null : paymentContext.paymentMethod(), now));
        long chatId = callbackQuery.getMessage().getChatId();
        int messageId = callbackQuery.getMessage().getMessageId();

        String[] parts = callbackQuery.getData().split(PAYLOAD_SEPARATOR, 2);
        if (parts.length < 2) return;

        String payload = parts[1];
        PaymentResult paymentResult;
        try {
            var accountId = userService.accountId(userId);
            if (payload.startsWith(TopUpMessage.CHECK_PREFIX)) {
                checkTopUp(callbackQuery, telegramClient, accountId, UUID.fromString(payload.substring(TopUpMessage.CHECK_PREFIX.length())));
                return;
            }
            paymentResult = paymentService.checkPayment(payload, accountId);
        } catch (IllegalArgumentException e) {
            answerQuery(callbackId, "Платёж не найден.", telegramClient);
            return;
        }
        log.info("Send request to payment service. Result: {}, userId: {}", paymentResult, userId);

        switch (paymentResult) {
            case CONFIRMED ->
                    editMessage(chatId, messageId, MessageText.CONFIRMED_PAY.getMessageText(), telegramClient);
            case CANCELED ->
                    editMessage(chatId, messageId, MessageText.CANCELED_PAY.getMessageText(), telegramClient);
            case PROCESSING ->
                answerQuery(callbackId, MessageText.PROCESSING_PAY.getMessageText(), telegramClient);
            case MANUAL_REVIEW ->
               answerQuery(callbackId, MessageText.MANUAL_REVIEW_PAY.getMessageText(), telegramClient);
            case EXPIRED ->
               answerQuery(callbackId, MessageText.EXPIRED_PAY.getMessageText(), telegramClient);

        }


    }

    private void checkTopUp(CallbackQuery query, TelegramClient client, UUID accountId, UUID requestId) {
        if (paymentService.getTopUp(requestId, accountId).isEmpty()) {
            answerQuery(query.getId(), "Платёж не найден.", client);
            return;
        }
        var result = paymentService.checkTopUp(requestId, accountId);
        var payment = paymentService.getTopUp(requestId, accountId).orElseThrow();
        var params = TopUpMessage.forPayment(payment);
        if (query.getMessage() instanceof Message message && !params.inlineKeyboard().equals(message.getReplyMarkup())) {
            try {
                client.execute(EditMessageText.builder().chatId(message.getChatId()).messageId(message.getMessageId())
                        .text(params.text()).parseMode("HTML").replyMarkup(params.inlineKeyboard()).build());
            } catch (TelegramApiException e) {
                throw new IllegalStateException("Could not update payment status", e);
            }
            return;
        }
        var text = result == PaymentResult.MANUAL_REVIEW ? MessageText.MANUAL_REVIEW_PAY : MessageText.PROCESSING_PAY;
        answerQuery(query.getId(), text.getMessageText(), client);
    }

    private void editMessage(long chatId, int messageId, String text, TelegramClient telegramClient) {
        EditMessageText editMessageText = EditMessageText
                .builder()
                .text(text)
                .chatId(chatId)
                .parseMode("HTML")
                .replyMarkup(InlineKeyboardMarkup
                        .builder()
                        .keyboardRow(new InlineKeyboardRow(
                                InlineKeyboardButton
                                        .builder()
                                        .text(ButtonText.BACK_TO_MENU.getText())
                                        .callbackData(CallbackName.BACK_TO_MENU.getCallbackName())
                                        .build()

                        ))
                        .build())
                .messageId(messageId)
                .build();
        try {
            telegramClient.execute(editMessageText);
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }

    private void answerQuery (String callbackId, String text, TelegramClient telegramClient) {
        AnswerCallbackQuery answerCallbackQuery = AnswerCallbackQuery
                .builder()
                .text(text)
                .callbackQueryId(callbackId)
                .showAlert(true)
                .build();
        try {
            telegramClient.execute(answerCallbackQuery);
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }
}
