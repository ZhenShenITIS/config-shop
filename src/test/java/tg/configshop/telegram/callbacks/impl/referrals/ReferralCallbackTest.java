package tg.configshop.telegram.callbacks.impl.referrals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.CallbackName;
import tg.configshop.dto.ReferralOverview;
import tg.configshop.services.ReferralService;
import tg.configshop.telegram.TelegramUserService;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReferralCallbackTest {
    @Test
    void displaysClickableLinksAndCopyInstructions() throws Exception {
        var result = referralMessage(List.of(
                new ReferralOverview.Code("FRIENDS", 3), new ReferralOverview.Code("MY_CHANNEL", 0)));
        assertEquals("HTML", result.getParseMode());
        assertTrue(result.getText().endsWith("""
                Доступно к выводу — <b>508 ₽</b>

                <b>Мои промокоды</b>

                FRIENDS · активаций 3

                <a href="https://t.me/crump_bot?start=FRIENDS">https://t.me/crump_bot?start=FRIENDS</a>

                MY_CHANNEL · активаций 0

                <a href="https://t.me/crump_bot?start=MY_CHANNEL">https://t.me/crump_bot?start=MY_CHANNEL</a>

                <i>Для копирования пригласительной ссылки нажмите на кнопку с нужным кодом ниже:</i>"""));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 9, 10})
    void pairsCopyButtonsInOrderBeforeMenuActions(int count) throws Exception {
        var codes = IntStream.range(0, count)
                .mapToObj(i -> new ReferralOverview.Code("REF_" + i, i)).toList();
        var result = referralMessage(codes);
        assertEquals(count > 0, result.getText().contains("Для копирования"));
        var rows = result.getReplyMarkup().getKeyboard();
        int copyRows = (count + 1) / 2;
        assertEquals(copyRows + 3, rows.size());
        for (int i = 0; i < count; i++) {
            var row = rows.get(i / 2);
            assertEquals(i == count - 1 && count % 2 == 1 ? 1 : 2, row.size());
            var button = row.get(i % 2);
            assertEquals(codes.get(i).code(), button.getText());
            assertEquals("https://t.me/crump_bot?start=" + codes.get(i).code(), button.getCopyText().getText());
        }
        assertEquals(CallbackName.WITHDRAW.getCallbackName(), rows.get(copyRows).getFirst().getCallbackData());
        assertEquals(CallbackName.ADD_REF_PROMO.getCallbackName(), rows.get(copyRows + 1).getFirst().getCallbackData());
        assertEquals(CallbackName.BACK_TO_MENU.getCallbackName(), rows.getLast().getFirst().getCallbackData());
    }

    private EditMessageText referralMessage(List<ReferralOverview.Code> codes) throws Exception {
        var accountId = UUID.randomUUID();
        var users = mock(TelegramUserService.class);
        var referrals = mock(ReferralService.class);
        when(users.accountId(42L)).thenReturn(accountId);
        when(referrals.getOverview(accountId)).thenReturn(new ReferralOverview(List.of(), codes, 508));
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
        edit.getValue().validate();
        return edit.getValue();
    }
}
