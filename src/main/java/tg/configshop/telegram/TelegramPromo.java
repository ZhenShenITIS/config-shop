package tg.configshop.telegram;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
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
import tg.configshop.dto.SubscriptionSummary;
import tg.configshop.exceptions.promocode.*;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.services.PromoCodeService;
import tg.configshop.services.SubscriptionAccessService;
import tg.configshop.telegram.callbacks.Callback;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramPromo implements Callback {
    private final PromoCodeService promos;
    private final SubscriptionAccessService subscriptions;
    private final TelegramUserService users;
    // Callback data is limited to 64 bytes. Keep the code and subscription together on the server.
    private final Cache<String, Choice> choices = CacheBuilder.newBuilder().maximumSize(5000)
            .expireAfterWrite(Duration.ofMinutes(15)).build();

    private record Choice(long userId, UUID subscriptionId, String code) {}

    @Override
    public CallbackName getCallback() { return CallbackName.PROMO_SUBSCRIPTION; }

    @Override
    public void processCallback(CallbackQuery query, TelegramClient client) {
        long userId = query.getFrom().getId();
        long chatId = query.getMessage().getChatId();
        var choice = choices.getIfPresent(query.getData());
        if (choice == null || choice.userId() != userId) {
            send(chatId, "Выбор устарел. Введите промокод ещё раз.", null, client);
            return;
        }
        choices.invalidate(query.getData());
        apply(users.accountId(userId), userId, chatId, choice.code(), choice.subscriptionId(), List.of(), false, client);
    }

    public boolean activate(long userId, long chatId, String code, boolean automatic, TelegramClient client) {
        var accountId = users.accountId(userId);
        var owned = subscriptions.list(accountId);
        return apply(accountId, userId, chatId, code, owned.size() == 1 ? owned.getFirst().id() : null, owned, automatic, client);
    }

    private boolean apply(UUID accountId, long userId, long chatId, String code, UUID subscriptionId, List<SubscriptionSummary> owned,
                          boolean automatic, TelegramClient client) {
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
            if (owned.size() > 1) {
                var keyboard = back();
                for (var subscription : owned) {
                    String key = getCallback().getCallbackName() + ":" + UUID.randomUUID();
                    choices.put(key, new Choice(userId, subscription.id(), code));
                    keyboard.keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                            .text("Подписка " + subscription.shortId()).callbackData(key).build()));
                }
                send(chatId, "Выберите подписку для продления", keyboard.build(), client);
                return true;
            }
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
