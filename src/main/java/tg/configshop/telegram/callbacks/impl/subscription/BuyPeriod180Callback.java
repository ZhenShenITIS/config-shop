package tg.configshop.telegram.callbacks.impl.subscription;

import org.springframework.stereotype.Component;
import tg.configshop.constants.CallbackName;
import tg.configshop.services.SubscriptionService;
import tg.configshop.telegram.TelegramUserService;

@Component
public class BuyPeriod180Callback extends AbstractBuyPeriodCallback {
    public BuyPeriod180Callback(SubscriptionService subscriptionService, TelegramUserService users) {
        super(subscriptionService, users);
    }

    public CallbackName getCallback() {
        return CallbackName.BUY_PERIOD_180;
    }
    @Override
    protected int getDaysPeriod() {
        return 180;
    }
}
