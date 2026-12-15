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
import tg.configshop.dto.TrafficPurchase;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.traffic.TrafficPackageNotFoundException;
import tg.configshop.exceptions.traffic.TrafficPurchaseConflictException;
import tg.configshop.services.TrafficPackageService;
import tg.configshop.telegram.callbacks.Callback;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ConfirmTrafficPurchaseCallback implements Callback {
    private final TelegramUserService userService;
    private static final String PAYLOAD_SEPARATOR = ":";

    private final TrafficPackageService trafficPackageService;

    @Value("${SUPPORT_USERNAME}")
    private String supportUsername;

    @Override
    public CallbackName getCallback() {
        return CallbackName.CONFIRM_TRAFFIC_PURCHASE;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        String[] parts = callbackQuery.getData().split(PAYLOAD_SEPARATOR);
        Long userId = callbackQuery.getFrom().getId();
        Long chatId = callbackQuery.getMessage().getChatId();
        Integer messageId = callbackQuery.getMessage().getMessageId();

        if (parts.length != 2 && parts.length != 4) {
            sendUnknownError(telegramClient, chatId, messageId);
            return;
        }

        int trafficGb;
        try {
            trafficGb = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            sendUnknownError(telegramClient, chatId, messageId);
            return;
        }

        try {
            var accountId = userService.accountId(userId);
            var subscriptionId = userService.subscriptionId(userId);
            var requestId = parts.length == 4 ? UUID.fromString(parts[3]) : UUID.randomUUID();
            var price = parts.length == 4 ? Long.parseLong(parts[2])
                    : trafficPackageService.getTrafficPackageByGb(accountId, trafficGb).getCost();
            var purchase = trafficPackageService.buyTraffic(accountId, subscriptionId, requestId, trafficGb, price);
            if (purchase.status() == TrafficPurchase.Status.COMPLETED) {
                sendSuccessMessage(telegramClient, chatId, messageId, trafficGb);
            } else {
                sendSupportMessage(telegramClient, chatId, messageId,
                        "Баланс списан. Начисление трафика требует проверки. Номер покупки <code>"
                                + purchase.id() + "</code>.");
            }
        } catch (InsufficientBalanceException e) {
            sendInsufficientBalanceMessage(telegramClient, chatId, messageId);
        } catch (tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException e) {
            throw new tg.configshop.telegram.SubscriptionSelectionException("Подписки объединяются. Попробуйте чуть позже.");
        } catch (TrafficPurchaseConflictException e) {
            sendPriceChanged(telegramClient, chatId, messageId, trafficGb);
        } catch (TrafficPackageNotFoundException e) {
            sendUnknownError(telegramClient, chatId, messageId);
        } catch (tg.configshop.telegram.SubscriptionSelectionException e) {
            throw e;
        } catch (Exception e) {
            e.printStackTrace();
            sendUnknownError(telegramClient, chatId, messageId);
        }
    }

    private void sendPriceChanged(TelegramClient client, Long chatId, Integer messageId, int trafficGb) {
        var keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                        .text("Посмотреть новую цену")
                        .callbackData(CallbackName.PREVIEW_TRAFFIC_PURCHASE.getCallbackName() + ":" + trafficGb).build()))
                .build();
        editMessage(client, chatId, messageId, "Цена изменилась. Подтвердите покупку по новой цене.", keyboard);
    }

    private void sendSuccessMessage(TelegramClient client, Long chatId, Integer messageId, int trafficGb) {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK_TO_MENU.getText())
                                .callbackData(CallbackName.BACK_TO_MENU.getCallbackName())
                                .build()
                ))
                .build();

        editMessage(client, chatId, messageId,
                MessageText.TRAFFIC_PURCHASE_SUCCESS.getMessageText().formatted(trafficGb),
                keyboard);
    }

    private void sendInsufficientBalanceMessage(TelegramClient client, Long chatId, Integer messageId) {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.TOP_UP.getText())
                                .callbackData(CallbackName.TOP_UP.getCallbackName())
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
        sendSupportMessage(client, chatId, messageId, MessageText.UNKNOWN_ERROR.getMessageText());
    }

    private void sendSupportMessage(TelegramClient client, Long chatId, Integer messageId, String text) {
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

        editMessage(client, chatId, messageId, text, keyboard);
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
