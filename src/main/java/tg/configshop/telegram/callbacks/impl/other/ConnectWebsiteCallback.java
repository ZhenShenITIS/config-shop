package tg.configshop.telegram.callbacks.impl.other;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.DialogStageName;
import tg.configshop.repositories.UserStateRepository;
import tg.configshop.repositories.WebUserRepository;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.dialogstages.impl.WebsiteCodeDialogStage;

@Component
@RequiredArgsConstructor
public class ConnectWebsiteCallback implements Callback {
    private final TelegramUserService users;
    private final UserStateRepository states;
    private final WebUserRepository webUsers;

    @Override
    public CallbackName getCallback() {
        return CallbackName.CONNECT_WEBSITE;
    }

    @Override
    public void processCallback(CallbackQuery query, TelegramClient client) {
        long telegramId = query.getFrom().getId();
        String error = null;
        if (query.getMessage() == null || query.getMessage().getChatId() != telegramId) {
            error = "Введите код в личном чате с ботом.";
        } else {
            var user = users.getUser(telegramId);
            if (user == null) {
                error = "Сначала зарегистрируйтесь в боте через /start.";
            } else if (webUsers.existsByAccountId(user.getAccount().getId())) {
                error = "Сайт уже подключён.";
            }
        }

        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(query.getId())
                    .text(error).showAlert(error != null).build());
            if (error != null) return;
            states.put(telegramId, DialogStageName.WEBSITE_CODE);
            client.execute(SendMessage.builder().chatId(telegramId)
                    .text("Введите шестизначный код со страницы «Привязать Telegram».\n\n"
                            + "Останется ссылка аккаунта с пополнениями. Если пополняли оба аккаунта или ни одного, "
                            + "останется ссылка старшего аккаунта. Срок и трафик сложатся только при пополнениях на обоих. "
                            + "Вторую ссылку на устройствах понадобится заменить.")
                    .replyMarkup(WebsiteCodeDialogStage.backButton()).build());
        } catch (TelegramApiException e) {
            throw new IllegalStateException("Cannot request website code", e);
        }
    }
}
