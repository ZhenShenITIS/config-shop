package tg.configshop.telegram.callbacks.impl.subscription;

import lombok.RequiredArgsConstructor;
import tg.configshop.telegram.TelegramUserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.dto.SubscriptionChangeResult;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.services.SubscriptionService;
import tg.configshop.telegram.callbacks.Callback;

import java.nio.charset.StandardCharsets;
import java.util.UUID;


@Component
@RequiredArgsConstructor
public class PurchaseCallback implements Callback {
    private final TelegramUserService userService;

    private final SubscriptionService subscriptionService;
    private static final String PAYLOAD_SEPARATOR = ":";

    @Value("${SUPPORT_USERNAME}")
    private String supportUsername;

    @Override
    public CallbackName getCallback() {
        return CallbackName.PURCHASE;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        String data = callbackQuery.getData();
        Long userId = callbackQuery.getFrom().getId();
        Long chatId = callbackQuery.getMessage().getChatId();
        Integer messageId = callbackQuery.getMessage().getMessageId();

        String[] parts = data.split(PAYLOAD_SEPARATOR);
        if (parts.length < 2) {
            sendUnknownError(telegramClient, chatId, messageId);
            return;
        }

        boolean hasQuote = parts.length == 2 && parts[1].length() == PurchaseButton.QUOTED_RENEWAL_LENGTH;
        if (!hasQuote && parts.length != 3 && parts.length != 5) {
            new BuySubMenuCallback(subscriptionService, userService).processCallback(callbackQuery, telegramClient);
            return;
        }
        try {
            var quote = hasQuote ? PurchaseButton.QuotedRenewal.decode(parts[1]) : null;
            int days = hasQuote ? quote.days() : Integer.parseInt(parts[1]);
            var accountId = userService.accountId(userId);
            var purchase = hasQuote
                    ? subscriptionService.renewSubscription(quote.operationId(), accountId, quote.subscriptionId(),
                            days, quote.devices(), quote.price())
                    : resumeLegacy(parts, data, userId, chatId, messageId, accountId, days);
            if (purchase == null) {
                sendPriceChanged(telegramClient, chatId, messageId, days);
                return;
            }
            switch (purchase.status()) {
                case COMPLETED -> sendSuccessMessage(telegramClient, chatId, messageId);
                case INSUFFICIENT_BALANCE -> sendInsufficientBalanceMessage(telegramClient, chatId, messageId);
                case TERMS_CHANGED -> sendPriceChanged(telegramClient, chatId, messageId, days);
                case MANUAL_REVIEW -> sendUnknownError(telegramClient, chatId, messageId);
                default -> sendPending(telegramClient, chatId, messageId, data);
            }
        } catch (InsufficientBalanceException e) {
            sendInsufficientBalanceMessage(telegramClient, chatId, messageId);
        } catch (SubscriptionChangeInProgressException e) {
            sendPending(telegramClient, chatId, messageId, data);
        } catch (tg.configshop.telegram.SubscriptionSelectionException e) {
            throw e;
        } catch (Exception e) {
            sendUnknownError(telegramClient, chatId, messageId);
        }
    }

    private SubscriptionChangeResult resumeLegacy(String[] parts, String data, Long userId,
            Long chatId, Integer messageId, UUID accountId, int days) {
        UUID subscriptionId = parts.length == 5 ? PurchaseButton.decode(parts[4]) : userService.subscriptionId(userId);
        UUID operationId = parts.length == 5 ? PurchaseButton.decode(parts[3])
                : UUID.nameUUIDFromBytes(("legacy-renewal:" + chatId + ":" + messageId + ":" + data)
                        .getBytes(StandardCharsets.UTF_8));
        return subscriptionService.resumeLegacyRenewal(operationId, accountId, subscriptionId, days,
                Integer.parseInt(parts[2])).orElse(null);
    }

    private void sendPriceChanged(TelegramClient client, Long chatId, Integer messageId, int days) {
        var keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                        .text("Посмотреть новую цену")
                        .callbackData(CallbackName.CONFIRM_BUY.getCallbackName() + ":" + days).build()))
                .build();
        editMessage(client, chatId, messageId, "Цена изменилась. Подтвердите покупку по новой цене.", keyboard);
    }

    private void sendPending(TelegramClient client, Long chatId, Integer messageId, String data) {
        var keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                        .text("Проверить продление").callbackData(data).build()))
                .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                        .text(ButtonText.BACK_TO_MENU.getText())
                        .callbackData(CallbackName.BACK_TO_MENU.getCallbackName()).build()))
                .build();
        editMessage(client, chatId, messageId, "Продление обрабатывается. Проверьте статус чуть позже.", keyboard);
    }

    private void sendSuccessMessage(TelegramClient client, Long chatId, Integer messageId) {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK_TO_MENU.getText())
                                .callbackData(CallbackName.BACK_TO_MENU.getCallbackName())
                                .build()
                ))
                .build();

        editMessage(client, chatId, messageId, MessageText.PURCHASE_SUCCESS.getMessageText(), keyboard);
    }

    private void sendInsufficientBalanceMessage(TelegramClient client, Long chatId, Integer messageId) {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.TOP_UP.getText())
                                .callbackData(CallbackName.TOP_UP.getCallbackName()) // Заглушка, как ты просил
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK_TO_MENU.getText())
                                .callbackData(CallbackName.BACK_TO_MENU.getCallbackName())
                                .build()
                ))
                .build();

        editMessage(client, chatId, messageId, MessageText.INSUFFICIENT_BALANCE.getMessageText(), keyboard);
    }

    private void sendUnknownError(TelegramClient client, Long chatId, Integer messageId) {

        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.SUPPORT.getText())
                                .url("https://t.me/" + supportUsername)
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK_TO_MENU.getText())
                                .callbackData(CallbackName.BACK_TO_MENU.getCallbackName())
                                .build()
                ))
                .build();

        editMessage(client, chatId, messageId, MessageText.UNKNOWN_ERROR.getMessageText(), keyboard);
    }

    private void editMessage(TelegramClient client, Long chatId, Integer messageId, String text, InlineKeyboardMarkup markup) {
        try {
            client.execute(EditMessageText.builder()
                    .chatId(chatId)
                    .messageId(messageId)
                    .text(text)
                    .parseMode("HTML")
                    .replyMarkup(markup)
                    .build());
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }
}
