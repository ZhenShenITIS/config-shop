package tg.configshop.services;

import tg.configshop.dto.SubscriptionChangeResult;
import tg.configshop.dto.SubscriptionPurchasePreview;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.subscription.SubscriptionNotFoundException;
import tg.configshop.model.Subscription;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface SubscriptionService {
    SubscriptionPurchasePreview previewPurchase(UUID accountId, int days, int devices);
    Map<Integer, Long> getBaseSubscriptionPrices(UUID accountId);
    List<Subscription> getSubscriptionOffers(UUID accountId, int days);
    int getMinDeviceCount ();
    int getMaxDeviceCount ();
    int getExtraPricePerDeviceByDays (int days) throws SubscriptionNotFoundException;
    int getTrafficLimitPerDevice ();
    void buySubscription(UUID accountId, UUID subscriptionId, int days, int devices) throws InsufficientBalanceException;
    SubscriptionChangeResult renewSubscription(UUID id, UUID accountId, UUID subscriptionId, int days, int devices);
    SubscriptionChangeResult renewSubscription(UUID id, UUID accountId, UUID subscriptionId, int days, int devices,
                                               long expectedPrice);
}
