package tg.configshop.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.dto.PromoActivation;
import tg.configshop.exceptions.promocode.*;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.services.PromoCodeService;
import tg.configshop.services.SubscriptionAccessService;
import tg.configshop.telegram.callbacks.Callback;

@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramPromo implements Callback {
    private final PromoCodeService promos;
    private final SubscriptionAccessService subscriptions;
    private final TelegramUserService users;

    // Old messages can still contain subscription selection buttons.
    @Override
    public CallbackName getCallback() { return CallbackName.PROMO_SUBSCRIPTION; }

    @Override
    public void processCallback(CallbackQuery query, TelegramClient client) {
        send(query.getMessage().getChatId(), "Введите промокод ещё раз.", null, client);
    }

    public boolean activate(long userId, long chatId, String code, boolean automatic, TelegramClient client) {
        var accountId = users.accountId(userId);
        var owned = subscriptions.list(accountId);
        var subscriptionId = owned.isEmpty() ? null : owned.getFirst().id();
        String responseText;
        try {
            var result = promos.activatePromoCode(code, accountId, subscriptionId);
            send(chatId, message(result), automatic ? null : back().build(), client);
            return true;
        } catch (PromoCodeNotFoundException e) {
            responseText = MessageText.PROMO_NOT_FOUND.getMessageText();
        } catch (PromoCodeAlreadyUsedException e) {
            responseText = MessageText.PROMO_ALREADY_USED.getMessageText();
        } catch (PromoCodeEndedException e) {
            responseText = MessageText.PROMO_ENDED.getMessageText();
        } catch (ReferralPromoCodeAlreadyUsedException e) {
            responseText = MessageText.REFERRAL_PROMO_ALREADY_USED.getMessageText();
        } catch (CyclicReferralException e) {
            responseText = MessageText.CYCLIC_REFERRAL_EXCEPTION.getMessageText();
        } catch (SelfReferralException e) {
            responseText = MessageText.SELF_REFERRAL_EXCEPTION.getMessageText();
        } catch (PromoSubscriptionRequiredException e) {
            responseText = "Для этого промокода нужна подписка.";
        } catch (SubscriptionChangeInProgressException e) {
            responseText = "Для этой подписки уже есть незавершённая операция. Попробуйте позже.";
        } catch (RuntimeException e) {
            log.warn("Promo activation failed", e);
            responseText = MessageText.PROMO_ERROR.getMessageText();
        }
        if (!automatic) send(chatId, responseText, back().build(), client);
        return false;
    }

    static String message(PromoActivation result) {
        if (result instanceof PromoActivation.Balance) return MessageText.PROMO_SUCCESS.getMessageText();
        var days = (PromoActivation.AccessDays) result;
        String subject = days.referral() ? "Ваш реферальный промокод" : "Промокод";
        return subject + switch (days.status()) {
            case PENDING -> " принят. Добавим дней доступа — " + days.days() + ".";
            case APPLIED -> " применён. Добавлено дней доступа — " + days.days() + ".";
            case MANUAL_REVIEW -> " требует проверки. Обратитесь в поддержку.";
        };
    }

    private static InlineKeyboardMarkup.InlineKeyboardMarkupBuilder<?, ?> back() {
        return InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                .text(ButtonText.BACK.getText()).callbackData(CallbackName.BACK_TO_MENU.getCallbackName()).build()));
    }

    private void send(long chatId, String text, InlineKeyboardMarkup keyboard, TelegramClient client) {
        try {
            client.execute(SendMessage.builder().chatId(chatId).text(text).replyMarkup(keyboard).parseMode("HTML").build());
        } catch (TelegramApiException e) {
            log.warn("Failed to deliver promo response", e);
        }
    }
}
