package tg.configshop.telegram.callbacks.impl.referrals;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.services.ReferralService;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.message_body.TelegramLinks;
import tg.configshop.util.StringUtil;

import java.util.ArrayList;

@Component
@RequiredArgsConstructor
public class ReferralCallback implements Callback {
    private final CallbackName callbackName = CallbackName.REFERRAL;
    private final ReferralService referralService;
    private final TelegramUserService userService;

    @Value("${TELEGRAM_BOT_USERNAME}")
    private String botUsername;

    @Override
    public CallbackName getCallback() {
        return callbackName;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        long userId = callbackQuery.getFrom().getId();
        long chatId = callbackQuery.getMessage().getChatId();
        int messageId = callbackQuery.getMessage().getMessageId();

        var overview = referralService.getOverview(userService.accountId(userId));
        var text = new StringBuilder("<b>Реферальная программа</b>\n\n")
                .append("Пригласите друзей по ссылке. При регистрации они получат 20 дней доступа. ")
                .append("За пополнения баланса вы получаете процент.\n\n");
        for (var level : overview.levels()) {
            text.append("%d-й уровень (%d%%) · %d чел. · %d ₽\n\n".formatted(
                    level.level(), level.percentage(), level.count(), level.earned()));
        }
        text.append("Доступно к выводу — <b>").append(overview.availableAmount()).append(" ₽</b>");

        var buttons = new ArrayList<InlineKeyboardButton>();
        if (!overview.codes().isEmpty()) text.append("\n\n<b>Мои промокоды</b>");
        for (var code : overview.codes()) {
            String link = "https://t.me/" + botUsername + "?start=" + code.code();
            text.append("\n\n").append(StringUtil.getSafeHtmlString(code.code()))
                    .append(" · активаций ").append(code.activations())
                    .append("\n").append(TelegramLinks.codeBlock(link));
            TelegramLinks.copyButton(code.code(), link).ifPresent(buttons::add);
        }
        if (!buttons.isEmpty()) {
            text.append("\n\n<i>Для копирования пригласительной ссылки нажмите на кнопку с нужным кодом ниже:</i>");
        }

        var keyboard = InlineKeyboardMarkup.builder();
        for (int i = 0; i < buttons.size(); i += 2) {
            keyboard.keyboardRow(new InlineKeyboardRow(buttons.subList(i, Math.min(i + 2, buttons.size()))));
        }
        InlineKeyboardMarkup markup = keyboard
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.WITHDRAW.getText())
                                .callbackData(CallbackName.WITHDRAW.getCallbackName())
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.ADD_PROMO.getText())
                                .callbackData(CallbackName.ADD_REF_PROMO.getCallbackName())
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
                .chatId(chatId)
                .messageId(messageId)
                .text(text.toString())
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
}
