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
import tg.configshop.services.SubscriptionService;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;

@Component
@RequiredArgsConstructor
public class BuySubMenuCallback implements Callback {

    private final SubscriptionService subscriptionService;
    private final TelegramUserService users;

    @Override
    public CallbackName getCallback() {
        return CallbackName.BUY_SUB_MENU;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        Long chatId = callbackQuery.getMessage().getChatId();
        Integer messageId = callbackQuery.getMessage().getMessageId();
        var prices = subscriptionService.getBaseSubscriptionPrices(users.accountId(callbackQuery.getFrom().getId()));

        var keyboard = InlineKeyboardMarkup.builder();
        prices.keySet().stream().sorted().forEach(days -> keyboard.keyboardRow(new InlineKeyboardRow(
                InlineKeyboardButton.builder()
                        .text("%d дней — %d ₽".formatted(days, prices.get(days)))
                        .callbackData(CallbackName.CONFIRM_BUY.getCallbackName() + ":" + days)
                        .build())));
        keyboard.keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                .text(ButtonText.BACK.getText())
                .callbackData(CallbackName.SUBSCRIPTION.getCallbackName())
                .build()));

        EditMessageText editMessage = EditMessageText.builder()
                .chatId(chatId)
                .messageId(messageId)
                .text(MessageText.BUY_SUBSCRIPTION_MENU_PERIOD.getMessageText())
                .parseMode("HTML")
                .replyMarkup(keyboard.build())
                .build();

        try {
            telegramClient.execute(editMessage);
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }
}
