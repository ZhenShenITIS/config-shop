package tg.configshop.telegram;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.dto.PromoActivation;
import tg.configshop.dto.SubscriptionSummary;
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
    void appliesPromoToTheOnlySubscriptionWithoutSelection() throws Exception {
        var sub = new SubscriptionSummary(UUID.randomUUID(), account, "First");
        when(users.accountId(42L)).thenReturn(account);
        when(subscriptions.list(account)).thenReturn(List.of(sub));
        when(codes.activatePromoCode("FRIENDS", account, sub.id())).thenReturn(
                new PromoActivation.AccessDays(UUID.randomUUID(), sub.id(), 15, PromoActivation.AccessDays.Status.PENDING, true));
        assertTrue(promo.activate(42, 42, "FRIENDS", true, client));
        var sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(sent.capture());
        assertNull(sent.getValue().getReplyMarkup());
        assertTrue(sent.getValue().getText().contains("реферальный промокод"));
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
