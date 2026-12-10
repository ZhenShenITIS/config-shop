package tg.configshop.services;

import org.junit.jupiter.api.Test;
import tg.configshop.constants.CallbackName;
import tg.configshop.dto.SubscriptionSummary;
import tg.configshop.model.Account;
import tg.configshop.model.BotUser;
import tg.configshop.repositories.BotUserRepository;
import tg.configshop.telegram.SubscriptionSelectionException;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.callbacks.Callback;
import tg.configshop.telegram.containers.CallbackContainer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelegramAdapterTest {
    private final UUID accountId = UUID.randomUUID(), subscriptionId = UUID.randomUUID();

    @Test void singleSubscriptionAdapterHandlesZeroAndManyExplicitly() {
        var repository = mock(BotUserRepository.class);
        var access = mock(SubscriptionAccessService.class);
        when(repository.findById(10L)).thenReturn(Optional.of(BotUser.builder().telegramId(10L)
                .account(Account.builder().id(accountId).build()).build()));
        var users = new TelegramUserService(repository, mock(BalanceService.class), access);
        when(access.list(accountId)).thenReturn(List.of());
        assertThrows(SubscriptionSelectionException.class, () -> users.subscriptionId(10L));
        when(access.list(accountId)).thenReturn(List.of(new SubscriptionSummary(subscriptionId, accountId, "first")));
        assertEquals(subscriptionId, users.subscriptionId(10L));
        when(access.list(accountId)).thenReturn(List.of(new SubscriptionSummary(subscriptionId, accountId, "first"),
                new SubscriptionSummary(UUID.randomUUID(), accountId, "second")));
        assertThrows(SubscriptionSelectionException.class, () -> users.subscriptionId(10L));
    }

    @Test void obsoletePurchaseButtonsLeadToCurrentMenus() {
        var subscription = mock(Callback.class);
        var pricing = mock(Callback.class);
        when(subscription.getCallback()).thenReturn(CallbackName.SUBSCRIPTION);
        when(pricing.getCallback()).thenReturn(CallbackName.BUY_SUB_MENU);
        var callbacks = new CallbackContainer(List.of(subscription, pricing));

        assertSame(subscription, callbacks.retrieveCallback(CallbackName.CONFIRM_DEVICE_PURCHASE.getCallbackName()));
        assertSame(pricing, callbacks.retrieveCallback(CallbackName.BUY_PERIOD_30.getCallbackName()));
    }
}
