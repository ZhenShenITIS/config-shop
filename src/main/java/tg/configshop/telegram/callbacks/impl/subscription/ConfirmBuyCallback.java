package tg.configshop.telegram.callbacks.impl.subscription;

import lombok.RequiredArgsConstructor;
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
import tg.configshop.telegram.TelegramUserService;

import java.util.UUID;
import tg.configshop.services.SubscriptionService;
import tg.configshop.telegram.callbacks.Callback;


@Component
@RequiredArgsConstructor
public class ConfirmBuyCallback implements Callback {

    private final SubscriptionService subscriptionService;
    private final TelegramUserService users;
    private static final String PAYLOAD_SEPARATOR = ":";

    @Override
    public CallbackName getCallback() {
        return CallbackName.CONFIRM_BUY;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        String data = callbackQuery.getData();

        String[] parts = data.split(PAYLOAD_SEPARATOR);

        if (parts.length < 2) {
            return;
        }

        int days;
        try {
            days = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }

        long userId = callbackQuery.getFrom().getId();
        var price = subscriptionService.getBaseSubscriptionPrices(users.accountId(userId)).get(days);
        if (price == null) return;

        String summaryText = MessageText.CONFIRM_BUY_SUMMARY.getMessageText().formatted(days, price);
        var renewal = new PurchaseButton.QuotedRenewal(UUID.randomUUID(), users.subscriptionId(userId),
                days, 0, price);
        String payCallbackData = CallbackName.PURCHASE.getCallbackName() + PAYLOAD_SEPARATOR + renewal.encode();

        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.CONFIRM_PAYMENT.getText().formatted(price))
                                .callbackData(payCallbackData)
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK.getText())
                                .callbackData(CallbackName.BUY_SUB_MENU.getCallbackName())
                                .build()
                ))
                .build();

        EditMessageText editMessage = EditMessageText.builder()
                .chatId(callbackQuery.getMessage().getChatId())
                .messageId(callbackQuery.getMessage().getMessageId())
                .text(summaryText)
                .parseMode("HTML")
                .replyMarkup(keyboard)
                .build();

        try {
            telegramClient.execute(editMessage);
        } catch (TelegramApiException e) {
        }
    }

}
