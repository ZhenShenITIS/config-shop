package tg.configshop.services.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tg.configshop.constants.PurchaseType;
import tg.configshop.dto.TrafficPurchase;
import tg.configshop.exceptions.AccountNotFoundException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.traffic.TrafficPurchaseConflictException;
import tg.configshop.external_api.remnawave.config.RemnawaveApiVersion;
import tg.configshop.exceptions.traffic.TrafficPackageNotFoundException;
import tg.configshop.model.Purchase;
import tg.configshop.model.TrafficPackage;
import tg.configshop.repositories.AccountRepository;
import tg.configshop.repositories.PurchaseRepository;
import tg.configshop.services.BalanceService;
import tg.configshop.services.ExternalTrafficService;
import tg.configshop.services.SubscriptionAccessService;
import tg.configshop.services.TrafficPackageService;
import tg.configshop.util.PriceUtil;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static tg.configshop.dto.TrafficPurchase.Status.*;

@Slf4j
@Service
public class TrafficPackageServiceImpl implements TrafficPackageService {
    private static final List<Integer> TRAFFIC_PACKAGE_SIZES = List.of(10, 30, 50, 100, 250, 500);
    private static final Duration APPLYING_TIMEOUT = Duration.ofMinutes(5);

    private final BalanceService balanceService;
    private final SubscriptionAccessService subscriptions;
    private final AccountRepository accounts;
    private final PurchaseRepository purchases;
    private final ExternalTrafficService externalTraffic;
    private final RemnawaveApiVersion apiVersion;
    private final TransactionTemplate transactions;

    public TrafficPackageServiceImpl(BalanceService balanceService, SubscriptionAccessService subscriptions,
                                     AccountRepository accounts, PurchaseRepository purchases,
                                     ExternalTrafficService externalTraffic, RemnawaveApiVersion apiVersion,
                                     PlatformTransactionManager transactionManager) {
        this.balanceService = balanceService;
        this.subscriptions = subscriptions;
        this.accounts = accounts;
        this.purchases = purchases;
        this.externalTraffic = externalTraffic;
        this.apiVersion = apiVersion;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Value("${TRAFFIC_PACKAGE_10_PRICE}")
    private long trafficPackage10Price;

    @Value("${TRAFFIC_PACKAGE_30_PRICE}")
    private long trafficPackage30Price;

    @Value("${TRAFFIC_PACKAGE_50_PRICE}")
    private long trafficPackage50Price;

    @Value("${TRAFFIC_PACKAGE_100_PRICE}")
    private long trafficPackage100Price;

    @Value("${TRAFFIC_PACKAGE_250_PRICE}")
    private long trafficPackage250Price;

    @Value("${TRAFFIC_PACKAGE_500_PRICE}")
    private long trafficPackage500Price;

    @Override
    public List<Integer> getAvailableTrafficPackageSizes() {
        return TRAFFIC_PACKAGE_SIZES;
    }

    private long basePrice(int trafficGb) {
        return switch (trafficGb) {
            case 10 -> trafficPackage10Price;
            case 30 -> trafficPackage30Price;
            case 50 -> trafficPackage50Price;
            case 100 -> trafficPackage100Price;
            case 250 -> trafficPackage250Price;
            case 500 -> trafficPackage500Price;
            default -> throw new TrafficPackageNotFoundException();
        };
    }

    @Override
    @Transactional(readOnly = true)
    public List<TrafficPackage> getAvailableTrafficPackages(UUID accountId) {
        var rate = trafficRate(accountId);
        return TRAFFIC_PACKAGE_SIZES.stream().map(gb -> trafficPackage(gb, rate)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public TrafficPackage getTrafficPackageByGb(UUID accountId, int trafficGb) {
        return trafficPackage(trafficGb, trafficRate(accountId));
    }

    private BigDecimal trafficRate(UUID accountId) {
        var rate = accounts.trafficPackageRate(accountId);
        if (rate == null) throw new AccountNotFoundException();
        return rate;
    }

    private TrafficPackage trafficPackage(int trafficGb, BigDecimal rate) {
        return TrafficPackage.builder().trafficGb(trafficGb).cost(PriceUtil.applyRate(basePrice(trafficGb), rate))
                .name("Пакет трафика на " + trafficGb + " ГБ").build();
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TrafficPurchase buyTraffic(UUID accountId, UUID subscriptionId, UUID requestId,
                                      int trafficGb, long expectedPrice) {
        var debit = transactions.execute(tx -> {
            accounts.findByIdWithLock(accountId).orElseThrow(SubscriptionAccessException::new);
            var subscription = subscriptions.requireOwned(accountId, subscriptionId);
            var existing = purchases.findByRemnawaveSubscription_IdAndTrafficRequestId(subscriptionId, requestId);
            if (existing.isPresent()) {
                var purchase = existing.get();
                if (purchase.getTrafficGb() != trafficGb || purchase.getPaidAmount() != expectedPrice) {
                    throw new TrafficPurchaseConflictException();
                }
                return new Debit(purchase, false);
            }
            subscriptions.requireNoMerge(subscriptionId);
            var rate = trafficRate(accountId);
            long currentPrice = PriceUtil.applyRate(basePrice(trafficGb), rate);
            if (currentPrice != expectedPrice) {
                throw new TrafficPurchaseConflictException();
            }
            apiVersion.select(subscription.remnawaveRef());
            var purchase = Purchase.builder()
                    .purchaseType(PurchaseType.TRAFFIC)
                    .account(subscription.getAccount())
                    .remnawaveSubscription(subscription)
                    .paidAmount(currentPrice)
                    .accountPriceRate(rate)
                    .trafficGb(trafficGb)
                    .trafficRequestId(requestId)
                    .trafficStatus(APPLYING)
                    .build();
            balanceService.purchase(purchase);
            return new Debit(purchase, true);
        });

        var purchase = debit.purchase();
        if (!debit.created()) {
            var status = purchase.getTrafficStatus();
            if (status == APPLYING && purchase.getCreatedAt().plus(APPLYING_TIMEOUT).isBefore(Instant.now())) {
                status = MANUAL_REVIEW;
            }
            return new TrafficPurchase(requestId, trafficGb, purchase.getPaidAmount(), status);
        }

        var status = COMPLETED;
        try {
            externalTraffic.applyTrafficPurchase(purchase.getRemnawaveSubscription().remnawaveRef(), trafficGb);
        } catch (RuntimeException e) {
            // A timeout may happen after Remnawave has already reset or updated the traffic.
            status = MANUAL_REVIEW;
            log.error("Could not verify traffic grant for purchase {} (request {}, subscription {}): {}",
                    purchase.getId(), requestId, subscriptionId, e.getClass().getSimpleName());
        }
        var finalStatus = status;
        transactions.executeWithoutResult(tx -> purchases.findById(purchase.getId()).orElseThrow()
                .setTrafficStatus(finalStatus));
        return new TrafficPurchase(requestId, trafficGb, purchase.getPaidAmount(), status);
    }

    private record Debit(Purchase purchase, boolean created) {}
}
