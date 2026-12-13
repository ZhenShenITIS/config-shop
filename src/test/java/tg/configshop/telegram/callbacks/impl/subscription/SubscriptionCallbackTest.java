package tg.configshop.telegram.callbacks.impl.subscription;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.external_api.remnawave.dto.user.UserTraffic;
import tg.configshop.model.BotUser;
import tg.configshop.services.ExternalSubscriptionService;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.services.SubscriptionAccessService;
import tg.configshop.services.SubscriptionChangeService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionCallbackTest {
    @Test
    void connectionShowsTheUrlInACodeBlockAndImportInstructions() throws Exception {
        String rawUrl = "https://example.com/subscription-id?x=1&y=2";
        long userId = 42L;
        BotUser botUser = tg.configshop.TestUsers.user(userId, "remote-user", 123L);
        var accountId = botUser.getAccount().getId();
        var subscriptionId = botUser.getSubscription().getId();
        var response = RemnawaveUserResponse.builder().id(123L).subscriptionUrl(rawUrl)
                .expireAt(Instant.now().plus(30, ChronoUnit.DAYS)).hwidDeviceLimit(0)
                .trafficLimitBytes(0L).userTraffic(new UserTraffic(0L, 0L)).build();

        var users = mock(TelegramUserService.class);
        var telegram = mock(TelegramClient.class);
        var changes = mock(SubscriptionChangeService.class);
        when(users.accountId(userId)).thenReturn(accountId);
        when(users.subscriptionId(userId)).thenReturn(subscriptionId);
        when(changes.connectionDetails(accountId, subscriptionId)).thenReturn(response);
        var callback = new SubscriptionCallback(users, new ExternalSubscriptionService(
                mock(RemnawaveClient.class), mock(SubscriptionAccessService.class), changes));

        var message = mock(Message.class);
        when(message.getChatId()).thenReturn(userId);
        when(message.getMessageId()).thenReturn(10);
        var query = new CallbackQuery();
        query.setFrom(new User(userId, "Test", false));
        query.setMessage(message);
        query.setData(CallbackName.SUBSCRIPTION.getCallbackName() + ":non-json");
        callback.processCallback(query, telegram);

        var edit = ArgumentCaptor.forClass(EditMessageText.class);
        verify(telegram).execute(edit.capture());
        var result = edit.getValue();
        assertTrue(result.getText().contains(
                "<pre><code class=\"копировать\">https://example.com/subscription-id?x=1&amp;y=2</code></pre>"));
        assertTrue(result.getText().contains("из буфера обмена"));
        assertEquals("42", result.getChatId());
        assertEquals(10, result.getMessageId());
        assertEquals(2, result.getReplyMarkup().getKeyboard().size());
        assertEquals(CallbackName.BUY_MENU.getCallbackName(),
                result.getReplyMarkup().getKeyboard().getFirst().getFirst().getCallbackData());
    }
}
