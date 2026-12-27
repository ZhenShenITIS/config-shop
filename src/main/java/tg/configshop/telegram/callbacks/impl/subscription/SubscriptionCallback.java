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
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.services.ExternalSubscriptionService;
import tg.configshop.telegram.SubscriptionSelectionException;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.message_body.TelegramLinks;
import tg.configshop.util.StringUtil;

@Component
@RequiredArgsConstructor
public class SubscriptionCallback implements Callback {
    private final TelegramUserService userService;
    private final ExternalSubscriptionService externalSubscriptionService;

    @Override
    public CallbackName getCallback() {
        return CallbackName.SUBSCRIPTION;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        Long userId = privateChatUser(callbackQuery);
        RemnawaveUser remoteUser = externalSubscriptionService.getExternalUserWithConnection(
                userService.accountId(userId), userService.subscriptionId(userId));

        show(callbackQuery, telegramClient, remoteUser, "");
    }

    static Long privateChatUser(CallbackQuery query) {
        Long userId = query.getFrom().getId();
        if (query.getMessage() == null || !userId.equals(query.getMessage().getChatId())) {
            throw new SubscriptionSelectionException("Откройте подписку в личном чате с ботом.");
        }
        return userId;
    }

    void show(CallbackQuery callbackQuery, TelegramClient telegramClient, RemnawaveUser remoteUser, String notice) {
        Long userId = callbackQuery.getFrom().getId();
        double usedTrafficGb = remoteUser.userTraffic().usedTraffic();
        double limitTrafficGb = remoteUser.trafficLimitGigaBytes();

        String statusEmoji = remoteUser.isActive() ? "🟢" : "🔴";
        String dateEnd = tg.configshop.util.DateUtil.getDateEndSubscription(remoteUser.expireAt());
        long daysLeft = remoteUser.daysLeft();
        String url = remoteUser.subscriptionUrl();
        String temp = MessageText.SUBSCRIPTION.getMessageText();
        String text = temp.formatted(
                StringUtil.getSafeHtmlString(callbackQuery.getFrom().getFirstName()),
                userId,
                userService.getBalance(userId),
                statusEmoji, dateEnd, daysLeft,
                usedTrafficGb, limitTrafficGb,
                connectionLink(url)
        ).replace("/ 0.00", "/ ∞").replace("/ 0,00", "/ ∞");

        var keyboard = InlineKeyboardMarkup.builder();
        if (url != null) {
            var connection = new InlineKeyboardRow();
            TelegramLinks.copyButton("Скопировать ссылку", url).ifPresent(connection::add);
            connection.add(InlineKeyboardButton.builder().text("Инструкция").url(url).build());
            keyboard.keyboardRow(connection);
            String reissue = CallbackName.REISSUE_LINK.getCallbackName() + ":" + remoteUser.linkVersion();
            keyboard.keyboardRow(new InlineKeyboardRow(button(ButtonText.REISSUE_LINK, reissue)));
        }
        keyboard.keyboardRow(new InlineKeyboardRow(
                button(ButtonText.BUY_SUBSCRIPTION, CallbackName.BUY_SUB_MENU.getCallbackName()),
                button(ButtonText.BUY_TRAFFIC, CallbackName.BUY_TRAFFIC_MENU.getCallbackName())));
        keyboard.keyboardRow(new InlineKeyboardRow(button(ButtonText.BACK, CallbackName.BACK_TO_MENU.getCallbackName())));
        edit(callbackQuery, telegramClient, notice + text, keyboard.build());
    }

    static InlineKeyboardButton button(ButtonText label, String data) {
        return InlineKeyboardButton.builder().text(label.getText()).callbackData(data).build();
    }

    static void edit(CallbackQuery callbackQuery, TelegramClient telegramClient, String text, InlineKeyboardMarkup markup) {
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
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Cannot display subscription", e);
        }
    }

    private String connectionLink(String url) {
        if (url == null) return "Ссылка для подключения пока недоступна.";
        return """
                🔗 <b>Ссылка для подключения</b>
                <blockquote>%s</blockquote>
                """.formatted(TelegramLinks.anchor(url));
    }
}
