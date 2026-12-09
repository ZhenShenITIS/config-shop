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

        if (parts.length < 3) {
            return;
        }

        int days;
        int devices;

        try {
            days = Integer.parseInt(parts[1]);
            devices = Integer.parseInt(parts[2]);
        } catch (NumberFormatException e) {
            return;
        }


        long userId = callbackQuery.getFrom().getId();
        var preview = subscriptionService.previewPurchase(users.accountId(userId), days, devices);
        long finalPrice = preview.totalPrice();

        String periodText = formatPeriod(days);

        String summaryText = MessageText.CONFIRM_BUY_SUMMARY.getMessageText().formatted(
                periodText,
                devices,
                preview.basePrice(),
                preview.extraDevices(),
                preview.extraPrice(),
                finalPrice
        );

        Long chatId = callbackQuery.getMessage().getChatId();
        Integer messageId = callbackQuery.getMessage().getMessageId();

        String backCallbackData = getBackCallbackNameByDays(days) + PAYLOAD_SEPARATOR + devices;

        var renewal = new PurchaseButton.QuotedRenewal(UUID.randomUUID(), users.subscriptionId(userId),
                days, devices, finalPrice);
        String payCallbackData = CallbackName.PURCHASE.getCallbackName() + PAYLOAD_SEPARATOR + renewal.encode();

        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.CONFIRM_PAYMENT.getText().formatted(finalPrice))
                                .callbackData(payCallbackData)
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK.getText())
                                .callbackData(backCallbackData)
                                .build()
                ))
                .build();

        EditMessageText editMessage = EditMessageText.builder()
                .chatId(chatId)
                .messageId(messageId)
                .text(summaryText)
                .parseMode("HTML")
                .replyMarkup(keyboard)
                .build();

        try {
            telegramClient.execute(editMessage);
        } catch (TelegramApiException e) {
        }
    }

    private String getBackCallbackNameByDays(int days) {
        return switch (days) {
            case 30 -> CallbackName.BUY_PERIOD_30.getCallbackName();
            case 90 -> CallbackName.BUY_PERIOD_90.getCallbackName();
            case 180 -> CallbackName.BUY_PERIOD_180.getCallbackName();
            case 360 -> CallbackName.BUY_PERIOD_360.getCallbackName();
            default -> CallbackName.BUY_SUB_MENU.getCallbackName();
        };
    }

    private String formatPeriod(int days) {
        return switch (days) {
            case 30 -> "1 месяц";
            case 90 -> "3 месяца";
            case 180 -> "6 месяцев";
            case 360 -> "1 год";
            default -> days + " дней";
        };
    }
}
