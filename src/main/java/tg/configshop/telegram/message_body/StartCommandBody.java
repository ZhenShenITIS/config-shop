package tg.configshop.telegram.message_body;

import tg.configshop.services.ExternalSubscriptionService;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import tg.configshop.constants.ButtonText;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.MessageText;
import tg.configshop.model.BotUser;
import tg.configshop.repositories.WebUserRepository;
import tg.configshop.telegram.TelegramRegistrationService;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.telegram.dto.BotMessageParams;
import tg.configshop.util.DateUtil;
import tg.configshop.util.StringUtil;

@Component
@RequiredArgsConstructor
public class StartCommandBody {
    private final TelegramRegistrationService registrationService;
    private final TelegramUserService userService;
    private final ExternalSubscriptionService externalSubscriptionService;
    private final WebUserRepository webUsers;

    @Value("${CONFIG_PANEL_SUB_URL}")
    private String subUrl;

    @Value("${SUPPORT_USERNAME}")
    private String supportUsername;

    @Value("${AGREEMENT_URL}")
    private String agreementUrl;

    @Value("${POLICY_URL}")
    private String policyUrl;



    public BotMessageParams getMessage (User user, String promoCode) {
        long userId = user.getId();
        BotUser botUser;
        if (!registrationService.isRegistered(userId)) {
            return getLegalAgreementMessage(user.getFirstName(), promoCode);
        } else {
            botUser = userService.getUser(userId);
        }

        String firstName = StringUtil.getSafeHtmlString(user.getFirstName());

        String selectionProblem = null;
        java.time.Instant expiry = java.time.Instant.EPOCH;
        try { expiry = externalSubscriptionService.getExternalUser(userService.accountId(userId), userService.subscriptionId(userId)).expireAt(); }
        catch (tg.configshop.telegram.SubscriptionSelectionException e) { selectionProblem = e.getMessage(); }
        String text = DateUtil.isExpired(expiry) ?
                MessageText.START_TEXT_EXPIRED.getMessageText().formatted(firstName)
                :
                MessageText.START_TEXT_ACTIVE.getMessageText().formatted(firstName, DateUtil.getDateEndSubscription(expiry));

        if (selectionProblem != null) text = selectionProblem;

        var keyboard = InlineKeyboardMarkup
                .builder()
//                .keyboardRow(new InlineKeyboardRow(
//                        InlineKeyboardButton
//                                .builder()
//                                .text(ButtonText.CONNECT.getText())
//                                .url(subUrl+"/"+botUser.getShortId())
//                                .build()
//                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton
                                .builder()
                                .text(ButtonText.BALANCE.getText().formatted(userService.getBalance(botUser.getId())))
                                .callbackData(CallbackName.BALANCE.getCallbackName())
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton
                                .builder()
                                .text(ButtonText.SUBSCRIPTION.getText())
                                .callbackData(CallbackName.SUBSCRIPTION.getCallbackName())
                                .build(),
                        InlineKeyboardButton
                                .builder()
                                .text(ButtonText.PROMO_CODE.getText())
                                .callbackData(CallbackName.PROMO_CODE.getCallbackName())
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton
                                .builder()
                                .text(ButtonText.REFERRAL.getText())
                                .callbackData(CallbackName.REFERRAL.getCallbackName())
                                .build(),
                        InlineKeyboardButton
                                .builder()
                                .text(ButtonText.SUPPORT.getText())
                                .url("t.me/" + supportUsername)
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton
                                .builder()
                                .text(ButtonText.INFO.getText())
                                .callbackData(CallbackName.DOCS_INFO.getCallbackName())
                                .build()
                ));
        if (!webUsers.existsByAccountId(botUser.getAccount().getId())) {
            keyboard.keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                    .text(ButtonText.CONNECT_WEBSITE.getText())
                    .callbackData(CallbackName.CONNECT_WEBSITE.getCallbackName()).build()));
        }

        return new BotMessageParams(text, keyboard.build());

    }

    private BotMessageParams getLegalAgreementMessage(String firstName, String promoCode) {

        String text = MessageText.START_LEGAL_NOTICE.getMessageText()
                .formatted(StringUtil.getSafeHtmlString(firstName), agreementUrl, policyUrl);
        String confirmCallbackData = CallbackName.DOCS_CONFIRM.getCallbackName();
        if (promoCode != null && promoCode.matches("[a-zA-Z0-9_-]{1,62}")) {
            confirmCallbackData += ":" + promoCode;
        }

        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.ACCEPT_RULES.getText())
                                .callbackData(confirmCallbackData)
                                .build()
                ))
                .keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder()
                                .text(ButtonText.DECLINE_RULES.getText())
                                .callbackData(CallbackName.DOCS_DECLINE.getCallbackName())
                                .build()
                ))
                .build();

        return new BotMessageParams(text, keyboard);
    }

}
