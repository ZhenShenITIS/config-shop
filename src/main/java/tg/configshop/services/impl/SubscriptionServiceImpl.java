package tg.configshop.services.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.dto.SubscriptionChangeResult;
import tg.configshop.dto.SubscriptionPurchasePreview;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.model.Subscription;
import tg.configshop.services.AccountService;
import tg.configshop.services.SubscriptionChangeService;
import tg.configshop.services.SubscriptionPricing;
import tg.configshop.services.SubscriptionService;
import tg.configshop.util.PriceUtil;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;


@Service
@RequiredArgsConstructor
public class SubscriptionServiceImpl implements SubscriptionService {
    private final SubscriptionChangeService changes;

    private final SubscriptionPricing pricing;
    private final AccountService accounts;

    @Override
    public void buySubscription(UUID accountId, UUID subscriptionId, int days, int devices) {
        var purchase = renewSubscription(UUID.randomUUID(), accountId, subscriptionId, days, devices);
        switch (purchase.status()) {
            case COMPLETED -> { }
            case INSUFFICIENT_BALANCE -> throw new InsufficientBalanceException();
            default -> throw new SubscriptionChangeInProgressException();
        }
    }

    @Override
    public SubscriptionChangeResult renewSubscription(UUID id, UUID accountId, UUID subscriptionId, int days, int devices) {
        return changes.renew(id, accountId, subscriptionId, days, devices);
    }

    @Override
    public SubscriptionChangeResult renewSubscription(UUID id, UUID accountId, UUID subscriptionId, int days, int devices,
                                                       long expectedPrice) {
        return changes.renew(id, accountId, subscriptionId, days, devices, expectedPrice);
    }

    @Override
    @Transactional(readOnly = true)
    public SubscriptionPurchasePreview previewPurchase(UUID accountId, int days, int devices) {
        var rate = accounts.requireAccount(accountId).getSubscriptionPriceRate();
        long base = PriceUtil.applyRate(pricing.getBaseSubscriptionCostByDays(days), rate);
        long total = pricing.getSubscriptionByDaysAndDevices(days, devices, rate).getCost();
        return new SubscriptionPurchasePreview(base, devices - getMinDeviceCount(), total - base, total);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Integer, Long> getBaseSubscriptionPrices(UUID accountId) {
        return pricing.getBaseSubscriptionPrices(accounts.requireAccount(accountId).getSubscriptionPriceRate());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Subscription> getSubscriptionOffers(UUID accountId, int days) {
        var rate = accounts.requireAccount(accountId).getSubscriptionPriceRate();
        return IntStream.rangeClosed(getMinDeviceCount(), getMaxDeviceCount())
                .mapToObj(devices -> pricing.getSubscriptionByDaysAndDevices(days, devices, rate)).toList();
    }

    @Override
    public int getMinDeviceCount() {
        return pricing.getMinDeviceCount();
    }

    @Override
    public int getMaxDeviceCount() {
        return pricing.getMaxDeviceCount();
    }

    @Override
    public int getExtraPricePerDeviceByDays(int days) {
        return pricing.getExtraPricePerDeviceByDays(days);
    }

    @Override
    public int getTrafficLimitPerDevice() {
        return pricing.getTrafficLimitPerDevice();
    }
}
