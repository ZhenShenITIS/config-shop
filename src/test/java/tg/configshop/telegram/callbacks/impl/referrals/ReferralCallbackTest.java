package tg.configshop.telegram.callbacks.impl.referrals;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.dto.ReferralOverview;
import tg.configshop.services.ReferralService;
import tg.configshop.telegram.TelegramUserService;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReferralCallbackTest {
    @Test
    void eachInvitationHasItsOwnCopyableLink() throws Exception {
        var accountId = UUID.randomUUID();
        var users = mock(TelegramUserService.class);
        var referrals = mock(ReferralService.class);
        when(users.accountId(42L)).thenReturn(accountId);
        when(referrals.getOverview(accountId)).thenReturn(new ReferralOverview(List.of(), List.of(
                new ReferralOverview.Code("FRIENDS", 3), new ReferralOverview.Code("MY_CHANNEL", 0)), 0));
        var callback = new ReferralCallback(referrals, users);
        ReflectionTestUtils.setField(callback, "botUsername", "crump_bot");
        var query = new CallbackQuery();
        query.setFrom(new User(42L, "Test", false));
        var message = mock(Message.class);
        when(message.getChatId()).thenReturn(42L);
        when(message.getMessageId()).thenReturn(10);
        query.setMessage(message);
        var telegram = mock(TelegramClient.class);

        callback.processCallback(query, telegram);

        var edit = ArgumentCaptor.forClass(EditMessageText.class);
        verify(telegram).execute(edit.capture());
        assertEquals("HTML", edit.getValue().getParseMode());
        assertTrue(edit.getValue().getText().contains("""
                <code>FRIENDS</code> · активаций 3
                <pre><code class="копировать">https://t.me/crump_bot?start=FRIENDS</code></pre>
                <code>MY_CHANNEL</code> · активаций 0
                <pre><code class="копировать">https://t.me/crump_bot?start=MY_CHANNEL</code></pre>
                """));
    }
}
