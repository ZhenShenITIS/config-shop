package tg.configshop.telegram.callbacks.impl.subscription;

import org.springframework.stereotype.Component;
import tg.configshop.constants.CallbackName;
import tg.configshop.services.SubscriptionService;
import tg.configshop.telegram.TelegramUserService;

@Component
public class BuyPeriod360Callback extends AbstractBuyPeriodCallback {
    public BuyPeriod360Callback(SubscriptionService subscriptionService, TelegramUserService users) {
        super(subscriptionService, users);
    }

    @Override
    public CallbackName getCallback() {
        return CallbackName.BUY_PERIOD_360;
    }


    @Override
    protected int getDaysPeriod() {
        return 360;
    }
}
