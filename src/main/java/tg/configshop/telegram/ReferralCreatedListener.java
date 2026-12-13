package tg.configshop.telegram;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.MessageText;
import tg.configshop.events.ReferralCreatedEvent;

@Component
@RequiredArgsConstructor
public class ReferralCreatedListener {
    private final TelegramClient telegramClient;
    private final TelegramUserService userService;

    @TransactionalEventListener
    public void handle (ReferralCreatedEvent event) {
        var recipient = userService.findByAccountId(event.referrerAccountId());
        if (recipient.isEmpty()) return;
        String text = MessageText.REFERRAL_CREATED.getMessageText();
        SendMessage sendMessage = SendMessage.builder()
                .chatId(recipient.get().getId())
                .text(text)
                .parseMode("HTML")
                .build();
        try {
            telegramClient.execute(sendMessage);
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }
}
