package tg.configshop.telegram.callbacks.impl.other;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.telegram.TelegramRegistrationService;
import tg.configshop.telegram.TelegramPromo;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.dto.BotMessageParams;
import tg.configshop.telegram.message_body.StartCommandBody;

@Component
@RequiredArgsConstructor
public class DocsConfirmCallback implements Callback {
    private final TelegramRegistrationService registrationService;
    private final StartCommandBody startCommandBody;
    private final TelegramPromo promo;
    @Override
    public CallbackName getCallback() {
        return CallbackName.DOCS_CONFIRM;
    }

    @Override
    public void processCallback(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        var user = callbackQuery.getFrom();
        String[] parts = callbackQuery.getData().split(":", 2);
        var created = registrationService.registerUser(user);
        if (created.isPresent() && parts.length == 2) {
            promo.activate(user.getId(), callbackQuery.getMessage().getChatId(), parts[1], true, telegramClient);
        }
        BotMessageParams botMessageParams = startCommandBody.getMessage(user, null);
        EditMessageText editMessageText = EditMessageText
                .builder()
                .text(botMessageParams.text())
                .messageId(callbackQuery.getMessage().getMessageId())
                .chatId(callbackQuery.getMessage().getChatId())
                .replyMarkup(botMessageParams.inlineKeyboard())
                .parseMode("HTML")
                .build();

        try {
            telegramClient.execute(editMessageText);
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }
}
