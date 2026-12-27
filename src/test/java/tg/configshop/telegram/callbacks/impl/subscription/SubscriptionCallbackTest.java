package tg.configshop.telegram.callbacks.impl.subscription;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.dto.UserTrafficInGigabytes;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SubscriptionCallbackTest {
    @Test
    void quotesTrafficRulesOnlyInSubscription() throws Exception {
        var text = subscriptionMessage(null).getText();
        assertTrue(text.contains("Трафик обходов: <b>"));
        assertTrue(text.contains("""
                <blockquote>• Обычные подключения НЕ расходуют трафик обходов
                • Для обычных подключений доступно 1 ТБ трафика в месяц
                • Расход больше 1 ТБ в месяц на обычных подключениях будет использовать трафик обходов</blockquote>
                """));
        for (var message : MessageText.values()) {
            if (message != MessageText.SUBSCRIPTION) {
                assertFalse(message.getMessageText().contains("1 ТБ"), message.name());
            }
        }
        assertFalse(MessageText.BUY_SUBSCRIPTION_MENU_PERIOD.getMessageText().contains("*"));
        assertFalse(MessageText.BUY_TRAFFIC_MENU.getMessageText().contains("*"));
        assertTrue(MessageText.BUY_TRAFFIC_MENU.getMessageText().contains("Покупка трафика обходов"));
        assertTrue(MessageText.TRAFFIC_PURCHASE_SUCCESS.getMessageText().formatted(10).contains("10 ГБ</b> трафика обходов"));
    }

    @Test
    void connectionOpensInstructionsFromAQuoteAndCopiesTheRawUrl() throws Exception {
        String rawUrl = "https://example.com/subscription-id?x=1&y=2";
        var result = subscriptionMessage(rawUrl);
        assertEquals("HTML", result.getParseMode());
        String escaped = "https://example.com/subscription-id?x=1&amp;y=2";
        assertTrue(result.getText().contains(
                "<blockquote><a href=\"" + escaped + "\">" + escaped + "</a></blockquote>"));
        assertTrue(result.getText().stripTrailing().endsWith("</a></blockquote>"));
        assertEquals("42", result.getChatId());
        assertEquals(10, result.getMessageId());
        var rows = result.getReplyMarkup().getKeyboard();
        assertEquals(4, rows.size());
        var copy = rows.getFirst().getFirst();
        assertEquals("Скопировать ссылку", copy.getText());
        assertEquals(rawUrl, copy.getCopyText().getText());
        var instructions = rows.getFirst().get(1);
        assertEquals("Инструкция", instructions.getText());
        assertEquals(rawUrl, instructions.getUrl());
        assertEquals("Перевыпустить ссылку на подписку", rows.get(1).getFirst().getText());
        assertEquals(CallbackName.REISSUE_LINK.getCallbackName() + ":" + RemnawaveUser.linkVersion(rawUrl),
                rows.get(1).getFirst().getCallbackData());
        assertEquals(CallbackName.BUY_SUB_MENU.getCallbackName(), rows.get(2).getFirst().getCallbackData());
        assertEquals(CallbackName.BUY_TRAFFIC_MENU.getCallbackName(), rows.get(2).get(1).getCallbackData());
        assertEquals(CallbackName.BACK_TO_MENU.getCallbackName(), rows.getLast().getFirst().getCallbackData());
    }

    @Test
    void keepsLongUrlsIntactAndOmitsInvalidCopyButtons() throws Exception {
        String prefix = "https://example.com/";
        String limit = prefix + "a".repeat(256 - prefix.length());
        assertEquals(limit, subscriptionMessage(limit).getReplyMarkup().getKeyboard()
                .getFirst().getFirst().getCopyText().getText());
        var longer = subscriptionMessage(limit + "b");
        assertTrue(longer.getText().contains(limit + "b</a></blockquote>"));
        var rows = longer.getReplyMarkup().getKeyboard();
        assertEquals(4, rows.size());
        assertEquals(limit + "b", rows.getFirst().getFirst().getUrl());
        var missing = subscriptionMessage(null);
        assertTrue(missing.getText().contains("Ссылка для подключения пока недоступна"));
        assertEquals(2, missing.getReplyMarkup().getKeyboard().size());
    }

    @Test
    void confirmsInPlaceAndUsesOnlyTheNewLinkAfterReissue() throws Exception {
        String oldUrl = "https://example.com/old";
        String newUrl = "https://example.com/new";
        var firstButton = subscriptionMessage(oldUrl).getReplyMarkup().getKeyboard().get(1).getFirst();
        var users = mock(TelegramUserService.class);
        var client = mock(TelegramClient.class);
        var service = mock(ExternalSubscriptionService.class);
        var callback = new ReissueLinkCallback(users, service, new SubscriptionCallback(users, service));
        var query = new CallbackQuery();
        query.setFrom(new User(42L, "Test", false));
        var message = mock(Message.class);
        when(message.getChatId()).thenReturn(42L);
        when(message.getMessageId()).thenReturn(10);
        query.setMessage(message);
        query.setData(firstButton.getCallbackData());
        callback.processCallback(query, client);
        verifyNoInteractions(service);

        var edit = ArgumentCaptor.forClass(EditMessageText.class);
        verify(client).execute(edit.capture());
        var confirm = edit.getValue();
        confirm.validate();
        assertTrue(confirm.getText().contains("перестанут работать"));
        var rows = confirm.getReplyMarkup().getKeyboard();
        assertEquals(CallbackName.SUBSCRIPTION.getCallbackName(), rows.getLast().getFirst().getCallbackData());
        query.setData(rows.getFirst().getFirst().getCallbackData());
        assertTrue(query.getData().length() <= 64);
        var owner = tg.configshop.TestUsers.user(42L, "remote", 123L);
        var accountId = owner.getAccount().getId();
        var id = owner.getSubscription().getId();
        when(users.accountId(42L)).thenReturn(accountId);
        when(users.subscriptionId(42L)).thenReturn(id);
        when(service.reissueLink(accountId, id, RemnawaveUser.linkVersion(oldUrl)))
                .thenReturn(RemnawaveUser.builder().subscriptionUrl(newUrl).expireAt(Instant.now())
                        .userTraffic(new UserTrafficInGigabytes(1, 1)).build());
        callback.processCallback(query, client);
        verify(client, times(2)).execute(edit.capture());
        var updated = edit.getValue();
        updated.validate();
        assertEquals(10, updated.getMessageId());
        assertFalse(updated.getText().contains(oldUrl));
        var connections = updated.getReplyMarkup().getKeyboard().getFirst();
        assertEquals(newUrl, connections.getFirst().getCopyText().getText());
        assertEquals(newUrl, connections.getLast().getUrl());
    }

    private EditMessageText subscriptionMessage(String rawUrl) throws Exception {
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
        edit.getValue().validate();
        return edit.getValue();
    }
}
