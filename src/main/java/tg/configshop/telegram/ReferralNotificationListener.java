package tg.configshop.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.MessageText;
import tg.configshop.events.ReferralRewardEvent;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReferralNotificationListener {

    private final TelegramClient telegramClient;
    private final TelegramUserService users;

    @Async
    @TransactionalEventListener
    public void handleRewardNotification(ReferralRewardEvent event) {

        var recipient = users.findByAccountId(event.referrerAccountId());
        if (recipient.isEmpty()) return;
        String text = MessageText.REFERRAL_REWARD_NOTIFICATION.getMessageText()
                .formatted(event.level(), event.rewardAmount());

        SendMessage sendMessage = SendMessage.builder()
                .chatId(recipient.get().getId())
                .text(text)
                .parseMode("HTML")
                .build();

        try {
            telegramClient.execute(sendMessage);
            log.info("Referral reward notification sent to user {}", recipient.get().getId());
        } catch (TelegramApiException e) {
            log.error("Failed to send referral reward notification to user {}: {}", recipient.get().getId(), e.getMessage());
        }
    }
}
