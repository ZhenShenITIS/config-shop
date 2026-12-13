package tg.configshop.telegram;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.dto.PromoActivation;
import tg.configshop.dto.SubscriptionSummary;
import tg.configshop.exceptions.promocode.PromoSubscriptionRequiredException;
import tg.configshop.services.PaymentService;
import tg.configshop.services.PromoCodeService;
import tg.configshop.services.SubscriptionAccessService;
import tg.configshop.telegram.commands.impl.StartCommand;
import tg.configshop.telegram.dto.BotMessageParams;
import tg.configshop.telegram.message_body.StartCommandBody;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelegramPromoTest {
    private final TelegramClient client = mock(TelegramClient.class);
    private final TelegramUserService users = mock(TelegramUserService.class);
    private final PromoCodeService codes = mock(PromoCodeService.class);
    private final SubscriptionAccessService subscriptions = mock(SubscriptionAccessService.class);
    private final TelegramPromo promo = new TelegramPromo(codes, subscriptions, users);
    private final UUID account = UUID.randomUUID();
    private final User user = new User(42L, "Test", false);

    @Test
    void multipleSubscriptionsRequireExplicitSelectionByTheSameUser() throws Exception {
        var first = new SubscriptionSummary(UUID.randomUUID(), account, "First");
        var second = new SubscriptionSummary(UUID.randomUUID(), account, "Second");
        when(users.accountId(42L)).thenReturn(account);
        when(subscriptions.list(account)).thenReturn(List.of(first, second));
        when(codes.activatePromoCode("FRIENDS", account, null)).thenThrow(new PromoSubscriptionRequiredException());
        when(codes.activatePromoCode("FRIENDS", account, second.id())).thenReturn(
                new PromoActivation.AccessDays(UUID.randomUUID(), second.id(), 15, PromoActivation.AccessDays.Status.PENDING, true));
        assertTrue(promo.activate(42, 42, "FRIENDS", true, client));
        var sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(sent.capture());
        var markup = (InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
        String key = markup.getKeyboard().stream().flatMap(List::stream)
                .filter(b -> b.getText().contains("Second")).findFirst().orElseThrow().getCallbackData();
        assertTrue(key.length() <= 64);
        var query = new CallbackQuery();
        query.setData(key);
        var message = mock(Message.class);
        when(message.getChatId()).thenReturn(42L);
        query.setMessage(message);
        query.setFrom(new User(43L, "Other", false));
        promo.processCallback(query, client);
        verify(codes, never()).activatePromoCode(any(), any(), eq(second.id()));
        query.setFrom(user);
        promo.processCallback(query, client);
        promo.processCallback(query, client);
        verify(codes).activatePromoCode("FRIENDS", account, second.id());
        verify(codes, never()).activatePromoCode(any(), any(), eq(first.id()));
        verify(client, times(4)).execute(sent.capture());
        assertEquals(1, sent.getAllValues().stream().filter(m -> m.getText().contains("реферальный промокод")).count());
    }

    @Test
    void numericPromoIsAStringAndPaymentLinksBypassActivation() {
        var menu = mock(StartCommandBody.class);
        var payments = mock(PaymentService.class);
        var registration = mock(TelegramRegistrationService.class);
        var command = new StartCommand(menu, users, payments, promo, registration);
        var message = mock(Message.class);
        when(message.getFrom()).thenReturn(user);
        when(message.getChatId()).thenReturn(42L);
        when(users.accountId(42L)).thenReturn(account);
        var request = UUID.randomUUID();
        when(message.getText()).thenReturn("/start topup_" + request, "/start 00123");
        when(payments.getTopUp(request, account)).thenReturn(Optional.empty());
        command.handleCommand(message, client);
        verify(payments).getTopUp(request, account);
        verifyNoInteractions(codes, subscriptions, registration);
        when(registration.isRegistered(42L)).thenReturn(true);
        when(menu.getMessage(user, "00123")).thenReturn(new BotMessageParams("Меню", null));
        when(subscriptions.list(account)).thenReturn(List.of());
        when(codes.activatePromoCode("00123", account, null)).thenReturn(new PromoActivation.Balance(100));
        command.handleCommand(message, client);
        verify(codes).activatePromoCode("00123", account, null);
    }
}
