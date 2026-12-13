package tg.configshop.telegram.dialogstages.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.DialogStageName;
import tg.configshop.constants.MessageText;
import tg.configshop.repositories.UserStateRepository;
import tg.configshop.telegram.TelegramPromo;
import tg.configshop.telegram.callbacks.impl.other.BackToMenuCallback;
import tg.configshop.telegram.dialogstages.DialogStage;

@RequiredArgsConstructor
@Component
public class PromoCodeInputDialogStage implements DialogStage {
    private final TelegramPromo promo;
    private final UserStateRepository stateRepository;
    private final BackToMenuCallback backToMenuCallback;

    @Override
    public DialogStageName getDialogStage() {
        return DialogStageName.PROMO_CODE_INPUT;
    }

    @Override
    public void processCallbackQuery(CallbackQuery callbackQuery, TelegramClient telegramClient) {
        if (CallbackName.BACK_TO_MENU.getCallbackName().equals(callbackQuery.getData())) {
            stateRepository.put(callbackQuery.getFrom().getId(), DialogStageName.NONE);
            backToMenuCallback.processCallback(callbackQuery, telegramClient);
            return;
        }
        AnswerCallbackQuery answer = AnswerCallbackQuery.builder()
                .callbackQueryId(callbackQuery.getId())
                .text(MessageText.PROMO_CODE_ALERT.getMessageText())
                .showAlert(false)
                .build();

        try {
            telegramClient.execute(answer);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void answerMessage(Message message, TelegramClient telegramClient) {
        long userId = message.getFrom().getId();
        if (message.hasText() && promo.activate(userId, message.getChatId(), message.getText().trim(), false, telegramClient)) {
            stateRepository.put(userId, DialogStageName.NONE);
        }
    }
}
