package tg.configshop.services;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tg.configshop.constants.PurchaseType;
import tg.configshop.constants.SubscriptionChangeStatus;
import tg.configshop.dto.PromoActivation.AccessDays;
import tg.configshop.dto.RenewalOperation;
import tg.configshop.dto.RenewalOptions;
import tg.configshop.dto.RenewalTerms;
import tg.configshop.dto.SubscriptionChangeResult;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.subscription.SubscriptionChangeConflictException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.config.RemnawaveApiVersion;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.model.Purchase;
import tg.configshop.model.RemnawaveSubscription;
import tg.configshop.model.SubscriptionChange;
import tg.configshop.quartz.services.SchedulerService;
import tg.configshop.repositories.AccountRepository;
import tg.configshop.repositories.SubscriptionChangeRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.ToLongBiFunction;

import static tg.configshop.constants.SubscriptionChangeStatus.*;

@Slf4j
@Service
public class SubscriptionChangeService {
    private static final int MAX_ATTEMPTS = 8;
    private final ReentrantLock[] locks = new ReentrantLock[64];
    private final TransactionTemplate transaction;
    private final SubscriptionChangeRepository changes;
    private final SubscriptionAccessService subscriptions;
    private final AccountRepository accounts;
    private final BalanceService balance;
    private final SubscriptionPricing pricing;
    private final RemnawaveClient panel;
    private final RemnawaveApiVersion apiVersion;
    private final SchedulerService reminders;

    public SubscriptionChangeService(PlatformTransactionManager transactions, SubscriptionChangeRepository changes,
                                     SubscriptionAccessService subscriptions, AccountRepository accounts,
                                     BalanceService balance, SubscriptionPricing pricing,
                                     RemnawaveClient panel, RemnawaveApiVersion apiVersion,
                                     SchedulerService reminders) {
        this.transaction = new TransactionTemplate(transactions);
        this.changes = changes;
        this.subscriptions = subscriptions;
        this.accounts = accounts;
        this.balance = balance;
        this.pricing = pricing;
        this.panel = panel;
        this.apiVersion = apiVersion;
        this.reminders = reminders;
        Arrays.setAll(locks, ignored -> new ReentrantLock());
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SubscriptionChangeResult renew(UUID id, UUID accountId, UUID subscriptionId, int days, int devices) {
        return result(renew(id, accountId, subscriptionId, days, devices, null, null));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SubscriptionChangeResult renew(UUID id, UUID accountId, UUID subscriptionId, int days, int devices,
                                          long expectedPrice) {
        if (!SubscriptionPricing.PERIODS.contains(days) || devices <= 0 || expectedPrice < 0) {
            throw new IllegalArgumentException("Invalid renewal terms");
        }
        return result(renew(id, accountId, subscriptionId, days, devices, expectedPrice, null));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RenewalOptions renewalOptions(UUID accountId, UUID subscriptionId) {
        var owned = subscriptions.requireOwned(accountId, subscriptionId);
        var rate = owned.getAccount().getSubscriptionPriceRate();
        var current = readPanel(owned);
        var expiry = current.expireAt().truncatedTo(ChronoUnit.MILLIS);
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        boolean expired = !expiry.isAfter(now);
        int devices = deviceLimit(current);
        var options = pricing.supportsDevices(devices)
                ? SubscriptionPricing.PERIODS.stream()
                    .map(days -> new RenewalOptions.Option(days, price(days, devices, rate),
                            (expired ? now : expiry).plus(days, ChronoUnit.DAYS))).toList()
                : List.<RenewalOptions.Option>of();
        return new RenewalOptions(expiry, devices, expired, options);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RenewalOperation confirmRenewal(UUID id, UUID accountId, UUID subscriptionId, RenewalTerms terms) {
        if (!SubscriptionPricing.PERIODS.contains(terms.days()) || terms.deviceLimit() <= 0 || terms.price() < 0) {
            throw new IllegalArgumentException("Invalid renewal terms");
        }
        return renewalOperation(renew(id, accountId, subscriptionId, terms.days(), terms.deviceLimit(), terms.price(),
                terms.currentExpiresAt().truncatedTo(ChronoUnit.MILLIS)));
    }

    @Transactional(readOnly = true)
    public Optional<RenewalOperation> renewalStatus(UUID id, UUID accountId, UUID subscriptionId) {
        return changes.findOwnedRenewal(id, subscriptionId, accountId).map(SubscriptionChangeService::renewalOperation);
    }

    private SubscriptionChange renew(UUID id, UUID accountId, UUID subscriptionId, int days, int devices,
                                     Long expectedPrice, Instant expectedExpiry) {
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            apiVersion.select(subscriptions.requireOwned(accountId, subscriptionId).remnawaveRef());
            var change = transaction.execute(tx -> {
                lockOwner(accountId, subscriptionId);
                var existing = changes.findById(id).orElse(null);
                if (existing == null) {
                    requireNoActiveChange(subscriptionId);
                    long price = expectedPrice == null
                            ? price(days, devices, accounts.subscriptionPriceRate(accountId)) : expectedPrice;
                    changes.reserveRenewal(id, subscriptionId, days, devices, price, expectedExpiry, Instant.now());
                    existing = changes.findById(id).orElseThrow();
                }
                if (existing.getPromoCodeId() != null || !existing.getSubscriptionId().equals(subscriptionId) || existing.getDays() != days
                        || existing.getDevices() != devices || !Objects.equals(existing.getExpectedExpiry(), expectedExpiry)
                        || (expectedPrice != null && existing.getPrice() != expectedPrice)) {
                    throw new SubscriptionChangeConflictException();
                }
                return existing;
            });
            return advance(change);
        } finally {
            lock.unlock();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AccessDays reservePromo(UUID id, UUID accountId, UUID subscriptionId, UUID promoCodeId, int days) {
        var subscription = lockOwner(accountId, subscriptionId);
        apiVersion.select(subscription.remnawaveRef());
        requireNoActiveChange(subscriptionId);
        var change = new SubscriptionChange(id, subscriptionId, days, 0, 0);
        change.setPromoCodeId(promoCodeId);
        return promoResult(changes.save(change));
    }

    @Transactional(readOnly = true)
    public Optional<AccessDays> promoStatus(UUID id, UUID accountId) {
        return changes.findOwnedPromo(id, accountId).map(SubscriptionChangeService::promoResult);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SubscriptionChangeResult buyDevices(UUID accountId, UUID subscriptionId, int devices,
                                               ToLongBiFunction<Instant, Integer> quote) {
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            var owned = subscriptions.requireOwned(accountId, subscriptionId);
            apiVersion.select(owned.remnawaveRef());
            requireNoActiveChange(subscriptionId);
            var current = readPanel(owned);
            long price = quote.applyAsLong(current.expireAt(), deviceLimit(current));
            var change = transaction.execute(tx -> {
                var subscription = lockOwner(accountId, subscriptionId);
                requireNoActiveChange(subscriptionId);
                var pending = new SubscriptionChange(UUID.randomUUID(), subscriptionId, 0, devices, price);
                return debit(pending, subscription, current, current.expireAt(), Math.addExact(deviceLimit(current), devices),
                        BigDecimal.ONE);
            });
            return result(advance(change));
        } finally {
            lock.unlock();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void retry(UUID id, UUID subscriptionId) {
        var lock = lock(subscriptionId);
        if (!lock.tryLock()) return;
        try {
            changes.findById(id).ifPresent(this::advance);
        } finally {
            lock.unlock();
        }
    }

    private SubscriptionChange advance(SubscriptionChange change) {
        if (!RETRYABLE.contains(change.getStatus()) || change.getNextAttemptAt().isAfter(Instant.now())) return change;
        try {
            var subscription = subscriptions.requireExisting(change.getSubscriptionId());
            boolean preparedNow = change.getStatus() == PREPARING;
            if (preparedNow) {
                var current = readPanel(subscription);
                change = prepareExtension(change, current);
            }
            if (change.getStatus() == APPLYING) {
                change = apply(change, subscription, preparedNow);
            }
            if (change.getStatus() == APPLIED) {
                reminders.rescheduleSubscriptionNotifications(subscription.getAccount().getId(), subscription.getId(),
                        change.getTargetExpiry());
                change = setStatus(change.getId(), COMPLETED);
            }
            return change;
        } catch (RuntimeException exception) {
            log.warn("Subscription change {} is pending after {}", change.getId(), exception.getClass().getSimpleName());
            return recordFailure(change.getId(), exception.getClass().getSimpleName());
        }
    }

    private SubscriptionChange prepareExtension(SubscriptionChange change, RemnawaveUserResponse current) {
        try {
            return transaction.execute(tx -> {
                var stored = changes.findById(change.getId()).orElseThrow();
                // The subscription is the owner of the operation even after its account is merged.
                var owner = subscriptions.requireExisting(stored.getSubscriptionId()).getAccount().getId();
                var subscription = lockOwner(owner, stored.getSubscriptionId());
                var currentExpiry = current.expireAt().truncatedTo(ChronoUnit.MILLIS);
                Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
                var expiry = currentExpiry.isAfter(now) ? currentExpiry : now;
                var target = expiry.plus(stored.getDays(), ChronoUnit.DAYS);
                if (stored.getPromoCodeId() != null) {
                    return prepareApplication(stored, current, target, null);
                }
                var rate = accounts.subscriptionPriceRate(owner);
                if (!matchesTerms(stored, currentExpiry, deviceLimit(current), rate)) {
                    stored.setStatus(TERMS_CHANGED);
                    stored.setLastError(null);
                    return stored;
                }
                return debit(stored, subscription, current, target, stored.getDevices(), rate);
            });
        } catch (InsufficientBalanceException e) {
            return setStatus(change.getId(), INSUFFICIENT_BALANCE);
        }
    }

    private boolean matchesTerms(SubscriptionChange stored, Instant expiry, int devices, BigDecimal rate) {
        return (stored.getExpectedExpiry() == null
                || (stored.getExpectedExpiry().equals(expiry) && stored.getDevices() == devices))
                && pricing.supportsDevices(stored.getDevices())
                && stored.getPrice() == price(stored.getDays(), stored.getDevices(), rate);
    }

    private long price(int days, int devices, BigDecimal rate) {
        return pricing.getSubscriptionByDaysAndDevices(days, devices, rate).getCost();
    }

    private SubscriptionChange debit(SubscriptionChange change, RemnawaveSubscription subscription,
                                     RemnawaveUserResponse current, Instant targetExpiry, int targetDevices, BigDecimal rate) {
        var builder = Purchase.builder().account(subscription.getAccount()).remnawaveSubscription(subscription)
                .accountPriceRate(rate).paidAmount(change.getPrice());
        var purchase = change.isRenewal()
                ? builder.subDays(change.getDays()).subDevices(change.getDevices()).build()
                : builder.purchaseType(PurchaseType.DEVICE).deviceCount(change.getDevices()).build();
        balance.purchase(purchase);
        // The ledger write flushes JPA. Set all fields of the paid operation together after it.
        change.setPurchaseId(purchase.getId());
        return prepareApplication(change, current, targetExpiry, targetDevices);
    }

    private SubscriptionChange prepareApplication(SubscriptionChange change, RemnawaveUserResponse current,
                                                  Instant targetExpiry, Integer targetDevices) {
        change.setPreviousExpiry(current.expireAt().truncatedTo(ChronoUnit.MILLIS));
        change.setPreviousDevices(targetDevices == null ? null : deviceLimit(current));
        change.setTargetExpiry(targetExpiry.truncatedTo(ChronoUnit.MILLIS));
        change.setTargetDevices(targetDevices);
        change.setStatus(APPLYING);
        change.setNextAttemptAt(Instant.now());
        change.setAttempts(0);
        change.setLastError(null);
        return changes.save(change);
    }

    private SubscriptionChange apply(SubscriptionChange change, RemnawaveSubscription subscription, boolean preparedNow) {
        if (!preparedNow) {
            var current = readPanel(subscription);
            if (matches(current, change.getTargetExpiry(), change.getTargetDevices())) {
                return setStatus(change.getId(), change.isRenewal() ? APPLIED : COMPLETED);
            }
            if (!matches(current, change.getPreviousExpiry(), change.getPreviousDevices())) {
                log.error("Remnawave state conflicts with subscription change {}", change.getId());
                return setStatus(change.getId(), MANUAL_REVIEW, "Remnawave state conflicts with recorded targets");
            }
        }

        if (change.isRenewal()) {
            var updated = panel.updateSubscription(subscription.remnawaveRef(), change.getTargetExpiry(), change.getTargetDevices());
            if (!matches(updated, change.getTargetExpiry(), change.getTargetDevices())) {
                throw new IllegalStateException("Remnawave did not confirm the requested change");
            }
            return setStatus(change.getId(), APPLIED);
        }
        panel.updateDeviceCount(subscription.remnawaveRef(), change.getTargetDevices());
        return setStatus(change.getId(), COMPLETED);
    }

    private RemnawaveUserResponse readPanel(RemnawaveSubscription subscription) {
        var current = panel.getUser(subscription.remnawaveRef());
        if (current == null || current.expireAt() == null
                || (subscription.getRemnawaveId() != null && current.id() != null
                    && !Objects.equals(subscription.getRemnawaveId(), current.id()))) {
            throw new IllegalStateException("Incomplete or conflicting Remnawave subscription state");
        }
        return current;
    }

    private static boolean matches(RemnawaveUserResponse current, Instant expiry, Integer devices) {
        return current != null && current.expireAt() != null
                && current.expireAt().truncatedTo(ChronoUnit.MILLIS).equals(expiry.truncatedTo(ChronoUnit.MILLIS))
                && (devices == null || deviceLimit(current) == devices);
    }

    private static int deviceLimit(RemnawaveUserResponse current) {
        return current.hwidDeviceLimit() == null ? 0 : current.hwidDeviceLimit();
    }

    private RemnawaveSubscription lockOwner(UUID accountId, UUID subscriptionId) {
        accounts.findByIdWithLock(accountId).orElseThrow(SubscriptionAccessException::new);
        return subscriptions.requireOwned(accountId, subscriptionId);
    }

    private void requireNoActiveChange(UUID subscriptionId) {
        if (changes.existsBySubscriptionIdAndStatusIn(subscriptionId, ACTIVE)) {
            throw new SubscriptionChangeInProgressException();
        }
    }

    private SubscriptionChange setStatus(UUID id, SubscriptionChangeStatus status) {
        return setStatus(id, status, null);
    }

    private SubscriptionChange setStatus(UUID id, SubscriptionChangeStatus status, String error) {
        return transaction.execute(tx -> {
            var stored = changes.findById(id).orElseThrow();
            stored.setStatus(status);
            if (status == APPLIED) stored.setExpiryConfirmed(true);
            stored.setLastError(error);
            stored.setAttempts(0);
            stored.setNextAttemptAt(Instant.now());
            return stored;
        });
    }

    private SubscriptionChange recordFailure(UUID id, String error) {
        return transaction.execute(tx -> {
            var stored = changes.findById(id).orElseThrow();
            int attempts = stored.getAttempts() + 1;
            stored.setAttempts(attempts);
            stored.setLastError(error);
            stored.setNextAttemptAt(Instant.now().plusSeconds(Math.min(300, 5L << attempts)));
            if (attempts >= MAX_ATTEMPTS) {
                stored.setStatus(MANUAL_REVIEW);
                log.error("Subscription change {} needs manual review", id);
            }
            return stored;
        });
    }

    private ReentrantLock lock(UUID subscriptionId) {
        // The application runs as one instance. The database also enforces one active operation per subscription.
        return locks[Math.floorMod(subscriptionId.hashCode(), locks.length)];
    }

    private static SubscriptionChangeResult result(SubscriptionChange change) {
        return new SubscriptionChangeResult(change.getId(), change.getPrice(), change.getStatus());
    }

    private static AccessDays promoResult(SubscriptionChange change) {
        var status = change.isExpiryConfirmed() ? AccessDays.Status.APPLIED
                : change.getStatus() == MANUAL_REVIEW ? AccessDays.Status.MANUAL_REVIEW : AccessDays.Status.PENDING;
        return new AccessDays(change.getId(), change.getSubscriptionId(), change.getDays(), status);
    }

    private static RenewalOperation renewalOperation(SubscriptionChange change) {
        return new RenewalOperation(change.getId(), change.getPrice(), change.getStatus(),
                change.getPurchaseId() != null, change.isExpiryConfirmed() ? change.getTargetExpiry() : null);
    }
}
