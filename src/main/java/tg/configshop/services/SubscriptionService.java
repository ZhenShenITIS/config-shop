package tg.configshop.services;

import tg.configshop.dto.SubscriptionChangeResult;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionService {
    Optional<SubscriptionChangeResult> resumeLegacyRenewal(UUID id, UUID accountId, UUID subscriptionId, int days, int devices);
    Map<Integer, Long> getBaseSubscriptionPrices(UUID accountId);
    SubscriptionChangeResult renewSubscription(UUID id, UUID accountId, UUID subscriptionId, int days, int quotedDevices,
                                               long expectedPrice);
}
