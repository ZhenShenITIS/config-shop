package tg.configshop.telegram.callbacks.impl.subscription;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.services.ExternalSubscriptionService;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.message_body.TelegramLinks;

@Component
@RequiredArgsConstructor
public class SubscriptionCallback implements Callback {
    private final CallbackName callbackName = CallbackName.SUBSCRIPTION;
    private final TelegramUserService userService;
    private final ExternalSubscriptionService externalSubscriptionService;

    @Override
    public CallbackName getCallback() {
        return callbackName;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        Long userId = callbackQuery.getFrom().getId();
        RemnawaveUser remoteUser = externalSubscriptionService.getExternalUserWithConnection(
                userService.accountId(userId), userService.subscriptionId(userId));

        double usedTrafficGb = remoteUser.userTraffic().usedTraffic();
        double limitTrafficGb = remoteUser.trafficLimitGigaBytes();

        String statusEmoji = remoteUser.isActive() ? "🟢" : "🔴";
        String dateEnd = tg.configshop.util.DateUtil.getDateEndSubscription(remoteUser.expireAt());
        long daysLeft = remoteUser.daysLeft();
        String url = remoteUser.subscriptionUrl();
        String temp = MessageText.SUBSCRIPTION.getMessageText();
        String text = temp.formatted(
                callbackQuery.getFrom().getFirstName(),
                userId,
                userService.getBalance(userId),
                statusEmoji, dateEnd, daysLeft,
                usedTrafficGb, limitTrafficGb,
                connectionInstructions(url)
        ).replace("/ 0.00", "/ ∞").replace("/ 0,00", "/ ∞");

        var keyboard = InlineKeyboardMarkup.builder();
        if (url != null) {
            TelegramLinks.copyButton("Скопировать ссылку", url)
                    .map(InlineKeyboardRow::new).ifPresent(keyboard::keyboardRow);
            keyboard.keyboardRow(new InlineKeyboardRow(
                    InlineKeyboardButton.builder().text("Инструкция").url(url).build()));
        }
        InlineKeyboardMarkup markup = keyboard
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BUY_SUB.getText())
                                .callbackData(CallbackName.BUY_MENU.getCallbackName())
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.BACK.getText())
                                .callbackData(CallbackName.BACK_TO_MENU.getCallbackName())
                                .build()
                ))
                .build();

        EditMessageText editMessage = EditMessageText.builder()
                .chatId(callbackQuery.getMessage().getChatId())
                .messageId(callbackQuery.getMessage().getMessageId())
                .text(text)
                .replyMarkup(markup)
                .parseMode("HTML")
                .disableWebPagePreview(true)
                .build();

        try {
            telegramClient.execute(editMessage);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private String connectionInstructions(String url) {
        if (url == null) return "Ссылка для подключения пока недоступна.";
        return """
                🔗 <b>Ссылка для подключения</b>
                <blockquote>%s</blockquote>
                Нажмите на ссылку, чтобы открыть инструкцию. Для ручной настройки скопируйте ссылку и добавьте её в VPN-клиент из буфера обмена.
                """.formatted(TelegramLinks.anchor(url));
    }
}
