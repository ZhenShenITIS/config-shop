package tg.configshop.telegram.message_body;

import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.dto.TopUpView;
import tg.configshop.telegram.dto.BotMessageParams;

import java.util.ArrayList;

public final class TopUpMessage {
    public static final String START_PREFIX = "topup_";
    public static final String CHECK_PREFIX = "topup:";

    private TopUpMessage() {}

    public static BotMessageParams forPayment(TopUpView payment) {
        var buttons = new ArrayList<InlineKeyboardRow>();
        boolean canPay = payment.state() == TopUpView.State.PENDING && payment.redirect() != null;
        String text = switch (payment.state()) {
            case CREATING, PENDING -> canPay
                    ? MessageText.PAYMENT_INSTRUCTION.getMessageText().formatted(payment.amount(), payment.id().toString())
                    : "Готовим ссылку для пополнения на %d ₽. Нажмите «Проверить оплату» чуть позже.".formatted(payment.amount());
            case CONFIRMED -> MessageText.CONFIRMED_PAY.getMessageText();
            case CANCELED -> MessageText.CANCELED_PAY.getMessageText();
            case FAILED -> "Не удалось создать платёж. Начните новое пополнение.";
            case MANUAL_REVIEW -> MessageText.MANUAL_REVIEW_PAY.getMessageText() + "\nID: <code>" + payment.id() + "</code>";
        };
        if (canPay) {
            buttons.add(new InlineKeyboardRow(InlineKeyboardButton.builder()
                    .text(ButtonText.PAY_ACTION.getText()).url(payment.redirect()).build()));
        }
        if (payment.state() == TopUpView.State.PENDING || payment.state() == TopUpView.State.CREATING
                || payment.state() == TopUpView.State.MANUAL_REVIEW) {
            buttons.add(new InlineKeyboardRow(InlineKeyboardButton.builder().text(ButtonText.CHECK_PAYMENT.getText())
                    .callbackData(CallbackName.CHECK_STATUS_PAYMENT.getCallbackName() + ":" + CHECK_PREFIX + payment.id())
                    .build()));
        } else {
            buttons.add(new InlineKeyboardRow(InlineKeyboardButton.builder().text(ButtonText.BACK_TO_MENU.getText())
                    .callbackData(CallbackName.BACK_TO_MENU.getCallbackName()).build()));
        }
        return new BotMessageParams(text, new InlineKeyboardMarkup(buttons));
    }
}
