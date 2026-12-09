package tg.configshop.telegram.dialogstages.impl;

import lombok.RequiredArgsConstructor;
import tg.configshop.telegram.TelegramUserService;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.DialogStageName;
import tg.configshop.constants.MessageText;
import tg.configshop.repositories.UserStateRepository;
import tg.configshop.services.PaymentService;
import tg.configshop.telegram.callbacks.impl.payment.TopUpCallback;
import tg.configshop.telegram.dialogstages.DialogStage;
import tg.configshop.telegram.message_body.TopUpMessage;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class PaymentStage implements DialogStage {
    private final TelegramUserService userService;
    private final UserStateRepository stateRepository;
    private final TopUpCallback topUpCallback;
    private final PaymentService paymentService;
    @org.springframework.beans.factory.annotation.Value("${TELEGRAM_BOT_USERNAME}")
    private String botUsername;


    @Override
    public DialogStageName getDialogStage() {
        return DialogStageName.PAYMENT;
    }

    @Override
    public void processCallbackQuery(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        if (CallbackName.TOP_UP.getCallbackName().equals(callbackQuery.getData())) {
            stateRepository.put(callbackQuery.getFrom().getId(), DialogStageName.NONE);
            topUpCallback.processCallback(callbackQuery, telegramClient);
            return;
        }
        AnswerCallbackQuery answer = AnswerCallbackQuery.builder()
                .callbackQueryId(callbackQuery.getId())
                .text(MessageText.INPUT_SUM_PAYMENT.getMessageText())
                .showAlert(false)
                .build();

        try {
            telegramClient.execute(answer);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void answerMessage(Message message, TelegramClient telegramClient) {
        long chatId = message.getChatId();
        long userId = message.getFrom().getId();
        long amount;
        try {
            amount = Long.parseLong(message.getText());
        } catch (NumberFormatException e) {
            sendNumberFormatError(chatId, telegramClient);
            return;
        }
        if (amount < paymentService.limits().minimum() || amount > paymentService.limits().maximum()) {
            sendSumError(chatId, telegramClient);
            return;
        }
        stateRepository.put(userId, DialogStageName.NONE);
        var requestId = UUID.nameUUIDFromBytes(("telegram-payment:" + chatId + ":" + message.getMessageId())
                .getBytes(StandardCharsets.UTF_8));
        String botUrl = "https://t.me/" + botUsername + "?start=" + TopUpMessage.START_PREFIX + requestId;
        var accountId = userService.accountId(userId);
        paymentService.createTopUp(requestId, amount,
                stateRepository.getPaymentContext(userId).paymentMethod().getIntMethod(), accountId,
                userId + "@telegram.org", botUrl, botUrl);
        var params = TopUpMessage.forPayment(paymentService.getTopUp(requestId, accountId).orElseThrow());
        var paymentMessage = SendMessage.builder().chatId(chatId).text(params.text())
                .parseMode("HTML").replyMarkup(params.inlineKeyboard()).build();
        try {
            telegramClient.execute(paymentMessage);
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }

    }

    private void sendNumberFormatError (long chatId, TelegramClient telegramClient) {
        SendMessage sendMessage = SendMessage
                .builder()
                .chatId(chatId)
                .text(MessageText.NUMBER_FORMAT_ERROR.getMessageText())
                .parseMode("HTML")
                .build();
        try {
            telegramClient.execute(sendMessage);
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }

    private void sendSumError (long chatId, TelegramClient telegramClient) {
        SendMessage sendMessage = SendMessage
                .builder()
                .chatId(chatId)
                .text(MessageText.SUM_PAY_ERROR.getMessageText().formatted(paymentService.limits().minimum(), paymentService.limits().maximum()))
                .parseMode("HTML")
                .build();
        try {
            telegramClient.execute(sendMessage);
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }
}
