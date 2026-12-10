package tg.configshop.services.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.dto.SubscriptionChangeResult;
import tg.configshop.services.AccountService;
import tg.configshop.services.SubscriptionChangeService;
import tg.configshop.services.SubscriptionPricing;
import tg.configshop.services.SubscriptionService;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SubscriptionServiceImpl implements SubscriptionService {
    private final SubscriptionChangeService changes;
    private final SubscriptionPricing pricing;
    private final AccountService accounts;

    @Override
    public SubscriptionChangeResult renewSubscription(UUID id, UUID accountId, UUID subscriptionId, int days,
                                                      int quotedDevices, long expectedPrice) {
        return changes.renewQuoted(id, accountId, subscriptionId, days, quotedDevices, expectedPrice);
    }

    @Override
    public Optional<SubscriptionChangeResult> resumeLegacyRenewal(UUID id, UUID accountId, UUID subscriptionId, int days,
                                                                  int devices) {
        return changes.resumeLegacyRenewal(id, accountId, subscriptionId, days, devices);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Integer, Long> getBaseSubscriptionPrices(UUID accountId) {
        return pricing.prices(accounts.requireAccount(accountId).getSubscriptionPriceRate());
    }
}
