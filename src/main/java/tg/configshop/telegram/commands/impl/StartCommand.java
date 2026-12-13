package tg.configshop.telegram.commands.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.telegram.commands.Command;
import tg.configshop.constants.CommandName;
import tg.configshop.telegram.dto.BotMessageParams;
import tg.configshop.telegram.message_body.StartCommandBody;
import tg.configshop.telegram.TelegramPromo;
import tg.configshop.telegram.TelegramRegistrationService;
import tg.configshop.services.PaymentService;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.message_body.TopUpMessage;

import java.util.UUID;


@Component
@RequiredArgsConstructor
public class StartCommand implements Command {
    private final CommandName commandName = CommandName.START;
    private final StartCommandBody startCommandBody;
    private final TelegramUserService users;
    private final PaymentService payments;
    private final TelegramPromo promo;
    private final TelegramRegistrationService registration;

    @Override
    public CommandName getCommand() {
        return commandName;
    }

    @Override
    public void handleCommand(Message message, TelegramClient telegramClient) {
        String[] parts = message.getText().split("\\s+", 2);
        String code = parts.length == 2 ? parts[1].trim() : null;
        long userId = message.getFrom().getId();
        BotMessageParams params;
        if (code != null && code.startsWith(TopUpMessage.START_PREFIX)) {
            params = paymentStatus(userId, code.substring(TopUpMessage.START_PREFIX.length()));
        } else {
            if (code != null && !code.isBlank() && registration.isRegistered(userId)) {
                promo.activate(userId, message.getChatId(), code, true, telegramClient);
            }
            params = startCommandBody.getMessage(message.getFrom(), code);
        }
        SendMessage sendMessage = SendMessage
                .builder()
                .chatId(message.getChatId())
                .replyMarkup(params.inlineKeyboard())
                .text(params.text())
                .parseMode("HTML")
                .build();
        try {
            telegramClient.execute(sendMessage);
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }


    private BotMessageParams paymentStatus(long telegramId, String id) {
        var missing = new BotMessageParams("Платёж не найден.", null);
        try {
            var accountId = users.accountId(telegramId);
            var requestId = UUID.fromString(id);
            if (payments.getTopUp(requestId, accountId).isEmpty()) return missing;
            payments.checkTopUp(requestId, accountId);
            return payments.getTopUp(requestId, accountId).map(TopUpMessage::forPayment).orElse(missing);
        } catch (IllegalArgumentException e) {
            return missing;
        }
    }
}
