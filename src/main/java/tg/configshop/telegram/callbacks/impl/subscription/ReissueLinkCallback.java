package tg.configshop.telegram.callbacks.impl.subscription;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.exceptions.subscription.StaleSubscriptionLinkException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.services.ExternalSubscriptionService;
import tg.configshop.telegram.SubscriptionSelectionException;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;

import static tg.configshop.telegram.callbacks.impl.subscription.SubscriptionCallback.button;
import static tg.configshop.telegram.callbacks.impl.subscription.SubscriptionCallback.edit;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReissueLinkCallback implements Callback {
    private final TelegramUserService users;
    private final ExternalSubscriptionService subscriptions;
    private final SubscriptionCallback subscription;

    @Override
    public CallbackName getCallback() {
        return CallbackName.REISSUE_LINK;
    }

    @Override
    public void processCallback(CallbackQuery query, TelegramClient client) {
        var userId = SubscriptionCallback.privateChatUser(query);
        var parts = query.getData().split(":", -1);
        if (parts.length < 2 || !parts[1].matches("[A-Za-z0-9_-]{43}")) {
            throw new SubscriptionSelectionException("Откройте подписку заново.");
        }
        var keyboard = InlineKeyboardMarkup.builder();
        var back = new InlineKeyboardRow(button(ButtonText.BACK, CallbackName.SUBSCRIPTION.getCallbackName()));
        if (parts.length == 2) {
            keyboard.keyboardRow(new InlineKeyboardRow(button(ButtonText.CONFIRM_BUY, query.getData() + ":confirm")));
            edit(query, client, """
                    <b>Перевыпустить ссылку на подписку?</b>

                    Старая ссылка и подключения по ней перестанут работать. Добавьте новую ссылку на все свои устройства.
                    Срок подписки и остаток трафика сохранятся.""", keyboard.keyboardRow(back).build());
            return;
        }
        if (parts.length != 3 || !"confirm".equals(parts[2])) {
            throw new SubscriptionSelectionException("Откройте подписку заново.");
        }

        var accountId = users.accountId(userId);
        var subscriptionId = users.subscriptionId(userId);
        RemnawaveUser updated;
        try {
            updated = subscriptions.reissueLink(accountId, subscriptionId, parts[1]);
        } catch (StaleSubscriptionLinkException e) {
            throw new SubscriptionSelectionException("Ссылка уже изменилась. Вернитесь в подписку за актуальной ссылкой.");
        } catch (SubscriptionChangeInProgressException e) {
            throw new SubscriptionSelectionException("Дождитесь завершения операции с подпиской.");
        } catch (RuntimeException e) {
            log.warn("Could not confirm link reissue for subscription {} ({})", subscriptionId, e.getClass().getSimpleName());
            edit(query, client, "Не удалось подтвердить перевыпуск. Вернитесь в подписку и проверьте текущую ссылку.",
                    keyboard.keyboardRow(back).build());
            return;
        }
        subscription.show(query, client, updated, "✅ Ссылка перевыпущена. Добавьте её на все свои устройства.\n\n");
    }
}
