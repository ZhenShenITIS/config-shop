package tg.configshop.services;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tg.configshop.constants.SubscriptionChangeStatus;
import tg.configshop.dto.PromoActivation.AccessDays;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.dto.RenewalOperation;
import tg.configshop.dto.RenewalOptions;
import tg.configshop.dto.RenewalTerms;
import tg.configshop.dto.SubscriptionChangeResult;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.subscription.StaleSubscriptionLinkException;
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
import tg.configshop.repositories.RemnawaveSubscriptionRepository;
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

import static tg.configshop.constants.SubscriptionChangeStatus.*;

@Slf4j
@Service
public class SubscriptionChangeService {
    private static final int MAX_ATTEMPTS = 8;
    private final ReentrantLock[] locks = new ReentrantLock[64];
    private final TransactionTemplate transaction;
    private final SubscriptionChangeRepository changes;
    private final SubscriptionAccessService subscriptions;
    private final RemnawaveSubscriptionRepository subscriptionRecords;
    private final RegistrationService registration;
    private final AccountRepository accounts;
    private final BalanceService balance;
    private final SubscriptionPricing pricing;
    private final RemnawaveClient panel;
    private final RemnawaveApiVersion apiVersion;
    private final SchedulerService reminders;

    public SubscriptionChangeService(PlatformTransactionManager transactions, SubscriptionChangeRepository changes,
                                     SubscriptionAccessService subscriptions, RemnawaveSubscriptionRepository subscriptionRecords,
                                     RegistrationService registration, AccountRepository accounts, BalanceService balance,
                                     SubscriptionPricing pricing,
                                     RemnawaveClient panel, RemnawaveApiVersion apiVersion,
                                     SchedulerService reminders) {
        this.transaction = new TransactionTemplate(transactions);
        this.changes = changes;
        this.subscriptions = subscriptions;
        this.subscriptionRecords = subscriptionRecords;
        this.registration = registration;
        this.accounts = accounts;
        this.balance = balance;
        this.pricing = pricing;
        this.panel = panel;
        this.apiVersion = apiVersion;
        this.reminders = reminders;
        Arrays.setAll(locks, ignored -> new ReentrantLock());
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SubscriptionChangeResult renewQuoted(UUID id, UUID accountId, UUID subscriptionId, int days, int quotedDevices,
                                                long price) {
        validateTerms(days, price);
        if (quotedDevices < 0) throw new IllegalArgumentException("Invalid legacy device count");
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            var change = transaction.execute(tx -> {
                lockOwner(accountId, subscriptionId);
                var existing = changes.findById(id).orElse(null);
                if (quotedDevices > 0) {
                    if (existing == null) return null;
                    if (existing.getDevices() != quotedDevices) throw new SubscriptionChangeConflictException();
                }
                return reserveRenewal(id, subscriptionId, days, price, null, false);
            });
            return change == null ? new SubscriptionChangeResult(id, price, TERMS_CHANGED) : result(advance(change));
        } finally {
            lock.unlock();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<SubscriptionChangeResult> resumeLegacyRenewal(UUID id, UUID accountId, UUID subscriptionId, int days,
                                                                  int devices) {
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            return changes.findOwnedRenewal(id, subscriptionId, accountId)
                    .filter(change -> devices > 0 && change.getDevices() == devices && change.getDays() == days)
                    .map(this::advance).map(SubscriptionChangeService::result);
        } finally {
            lock.unlock();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RenewalOptions renewalOptions(UUID accountId, UUID subscriptionId) {
        var owned = subscriptions.requireOwned(accountId, subscriptionId);
        return options(readPanel(owned).expireAt().truncatedTo(ChronoUnit.MILLIS),
                owned.getAccount().getSubscriptionPriceRate());
    }

    @Transactional(readOnly = true)
    public RenewalOptions initialOptions(UUID accountId) {
        requireNoSubscription(accountId);
        var account = accounts.findById(accountId).orElseThrow(SubscriptionAccessException::new);
        return options(null, account.getSubscriptionPriceRate());
    }

    private RenewalOptions options(Instant expiry, BigDecimal rate) {
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        boolean estimated = expiry == null || !expiry.isAfter(now);
        var start = estimated ? now : expiry;
        return new RenewalOptions(expiry, estimated, SubscriptionPricing.PERIODS.stream()
                .map(days -> new RenewalOptions.Option(days, pricing.price(days, rate), start.plus(days, ChronoUnit.DAYS)))
                .toList());
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RenewalOperation confirmRenewal(UUID id, UUID accountId, UUID subscriptionId, RenewalTerms terms) {
        validateTerms(terms.days(), terms.price());
        if (terms.currentExpiresAt() == null) throw new IllegalArgumentException("Missing current expiry");
        var expiry = terms.currentExpiresAt().truncatedTo(ChronoUnit.MILLIS);
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            var change = transaction.execute(tx -> {
                lockOwner(accountId, subscriptionId);
                return reserveRenewal(id, subscriptionId, terms.days(), terms.price(), expiry, false);
            });
            return renewalOperation(advance(change));
        } finally {
            lock.unlock();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RenewalOperation confirmInitialPurchase(UUID id, UUID accountId, RenewalTerms terms) {
        validateTerms(terms.days(), terms.price());
        if (terms.currentExpiresAt() != null) throw new IllegalArgumentException("Initial purchase has no current expiry");
        var change = transaction.execute(tx -> findInitialAttempt(id, accountId));
        if (change == null) {
            var initial = registration.provisionInitialPurchase(accountId);
            change = transaction.execute(tx -> {
                var existing = findInitialAttempt(id, accountId);
                if (existing != null) return existing;
                // The subscription and the recoverable purchase attempt must become visible together.
                var subscription = registration.registerInitialPurchase(accountId, initial);
                return reserveRenewal(id, subscription.id(), terms.days(), terms.price(), null, true);
            });
        }
        var lock = lock(change.getSubscriptionId());
        lock.lock();
        try {
            var stored = changes.findOwnedInitialPurchase(id, accountId).orElseThrow(SubscriptionAccessException::new);
            checkTerms(stored, stored.getSubscriptionId(), terms.days(), terms.price(), null, true);
            return renewalOperation(advance(stored));
        } finally {
            lock.unlock();
        }
    }

    private SubscriptionChange findInitialAttempt(UUID id, UUID accountId) {
        accounts.findByIdWithLock(accountId).orElseThrow(SubscriptionAccessException::new);
        var existing = changes.findOwnedInitialPurchase(id, accountId).orElse(null);
        if (existing == null) {
            if (changes.existsById(id)) throw new SubscriptionChangeConflictException();
            requireNoSubscription(accountId);
        }
        return existing;
    }

    private void requireNoSubscription(UUID accountId) {
        if (subscriptionRecords.existsByAccount_Id(accountId)) throw new SubscriptionChangeConflictException();
    }

    @Transactional(readOnly = true)
    public Optional<RenewalOperation> initialPurchaseStatus(UUID id, UUID accountId) {
        return changes.findOwnedInitialPurchase(id, accountId).map(SubscriptionChangeService::renewalOperation);
    }

    @Transactional(readOnly = true)
    public Optional<RenewalOperation> renewalStatus(UUID id, UUID accountId, UUID subscriptionId) {
        return changes.findOwnedRenewal(id, subscriptionId, accountId).map(SubscriptionChangeService::renewalOperation);
    }

    private SubscriptionChange reserveRenewal(UUID id, UUID subscriptionId, int days, long price,
                                              Instant expectedExpiry, boolean initialPurchase) {
        var existing = changes.findById(id).orElse(null);
        if (existing == null) {
            requireNoActiveChange(subscriptionId);
            changes.reserveRenewal(id, subscriptionId, days, 0, price, expectedExpiry, initialPurchase, Instant.now());
            existing = changes.findById(id).orElseThrow();
        }
        checkTerms(existing, subscriptionId, days, price, expectedExpiry, initialPurchase);
        return existing;
    }

    private static void validateTerms(int days, long price) {
        if (!SubscriptionPricing.PERIODS.contains(days) || price < 0) {
            throw new IllegalArgumentException("Invalid renewal terms");
        }
    }

    private static void checkTerms(SubscriptionChange existing, UUID subscriptionId, int days, long price,
                                   Instant expectedExpiry, boolean initialPurchase) {
        if (existing.getPromoCodeId() != null || !existing.getSubscriptionId().equals(subscriptionId)
                || existing.getDays() != days || existing.getPrice() != price || existing.isInitialPurchase() != initialPurchase
                || !Objects.equals(existing.getExpectedExpiry(), expectedExpiry)) {
            throw new SubscriptionChangeConflictException();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RemnawaveUserResponse connectionDetails(UUID accountId, UUID subscriptionId) {
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            var owned = subscriptions.requireOwned(accountId, subscriptionId);
            var current = readPanel(owned);
            // A revoke may have succeeded even if its response was lost.
            if (current.safeSubscriptionUrl() != null && current.shortUuid() != null) {
                validateConnection(owned, current);
                syncShortId(owned, current);
            }
            // Old in-flight changes can still need their recorded device limits for reconciliation.
            if (current.subscriptionUrl() != null && !current.subscriptionUrl().isBlank()
                    && !Objects.equals(current.hwidDeviceLimit(), 0)
                    && !changes.existsBySubscriptionIdAndStatusIn(subscriptionId, ACTIVE)) {
                panel.updateDeviceCount(owned.remnawaveRef(), 0);
            }
            return current;
        } finally {
            lock.unlock();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RemnawaveUserResponse reissueLink(UUID accountId, UUID subscriptionId, String expectedVersion) {
        var lock = lock(subscriptionId);
        lock.lock();
        try {
            var owned = subscriptions.requireOwned(accountId, subscriptionId);
            requireNoActiveChange(subscriptionId);
            var current = readPanel(owned);
            validateConnection(owned, current);
            if (!RemnawaveUser.linkVersion(current.subscriptionUrl()).equals(expectedVersion)) {
                throw new StaleSubscriptionLinkException();
            }

            var updated = panel.revokeSubscription(owned.remnawaveRef());
            validateConnection(owned, updated);
            if (updated.shortUuid().equals(current.shortUuid())
                    || updated.subscriptionUrl().equals(current.subscriptionUrl())) {
                throw new IllegalStateException("Remnawave did not rotate the subscription link");
            }
            syncShortId(owned, updated);
            return updated;
        } finally {
            lock.unlock();
        }
    }

    private void validateConnection(RemnawaveSubscription owned, RemnawaveUserResponse user) {
        if (user == null || user.expireAt() == null || user.shortUuid() == null || user.shortUuid().isBlank()
                || !apiVersion.identifier(owned.remnawaveRef()).equals(apiVersion.isV2() ? user.uuid() : user.id())
                || (owned.getRemnawaveId() != null && user.id() != null && !owned.getRemnawaveId().equals(user.id()))
                || user.safeSubscriptionUrl() == null) {
            throw new IllegalStateException("Incomplete or conflicting Remnawave connection");
        }
    }

    private void syncShortId(RemnawaveSubscription owned, RemnawaveUserResponse user) {
        var shortId = user.shortUuid();
        if (shortId.equals(owned.getShortId())) return;
        if (subscriptionRecords.updateShortId(owned.getId(), owned.getAccount().getId(), shortId) != 1) {
            throw new SubscriptionAccessException();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AccessDays reservePromo(UUID id, UUID accountId, UUID subscriptionId, UUID promoCodeId, int days, boolean referral) {
        lockOwner(accountId, subscriptionId);
        requireNoActiveChange(subscriptionId);
        var change = new SubscriptionChange(id, subscriptionId, days, 0, 0);
        change.setPromoCodeId(promoCodeId);
        return promoResult(changes.save(change), referral);
    }

    @Transactional(readOnly = true)
    public Optional<AccessDays> promoStatus(UUID id, UUID accountId) {
        return changes.findOwnedPromo(id, accountId).map(change -> promoResult(change, changes.isReferral(change.getPromoCodeId())));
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
            // The migration can archive an already reserved renewal. The merge waits for it to finish.
            var subscription = subscriptionRecords.findById(change.getSubscriptionId()).orElseThrow();
            boolean preparedNow = change.getStatus() == PREPARING;
            if (preparedNow) {
                var current = readPanel(subscription);
                change = prepareExtension(change, current);
            }
            if (change.getStatus() == APPLYING) {
                change = apply(change, subscription, preparedNow);
            }
            if (change.getStatus() == APPLIED) {
                if (!subscription.isArchived()) {
                    reminders.rescheduleSubscriptionNotifications(subscription.getAccount().getId(), subscription.getId(),
                            change.getTargetExpiry());
                }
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
                var subscription = subscriptionRecords.findById(stored.getSubscriptionId()).orElseThrow();
                var owner = subscription.getAccount().getId();
                accounts.findByIdWithLock(owner).orElseThrow(SubscriptionAccessException::new);
                apiVersion.select(subscription.remnawaveRef());
                var currentExpiry = current.expireAt().truncatedTo(ChronoUnit.MILLIS);
                Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
                var expiry = currentExpiry.isAfter(now) ? currentExpiry : now;
                var target = expiry.plus(stored.getDays(), ChronoUnit.DAYS);
                if (stored.getPromoCodeId() != null) {
                    return prepareApplication(stored, current, target, null);
                }
                var rate = accounts.subscriptionPriceRate(owner);
                if (stored.getDevices() != 0
                        || (stored.getExpectedExpiry() != null && !stored.getExpectedExpiry().equals(currentExpiry))
                        || stored.getPrice() != pricing.price(stored.getDays(), rate)) {
                    stored.setStatus(TERMS_CHANGED);
                    stored.setLastError(null);
                    return stored;
                }
                return debit(stored, subscription, current, target, rate);
            });
        } catch (InsufficientBalanceException e) {
            return setStatus(change.getId(), INSUFFICIENT_BALANCE);
        }
    }

    private SubscriptionChange debit(SubscriptionChange change, RemnawaveSubscription subscription,
                                     RemnawaveUserResponse current, Instant targetExpiry, BigDecimal rate) {
        var purchase = Purchase.builder().account(subscription.getAccount()).remnawaveSubscription(subscription)
                .accountPriceRate(rate).paidAmount(change.getPrice()).subDays(change.getDays()).build();
        balance.purchase(purchase);
        // The ledger write flushes JPA. Set all fields of the paid operation together after it.
        change.setPurchaseId(purchase.getId());
        return prepareApplication(change, current, targetExpiry, 0);
    }

    private SubscriptionChange prepareApplication(SubscriptionChange change, RemnawaveUserResponse current,
                                                  Instant targetExpiry, Integer targetDevices) {
        change.setPreviousExpiry(current.expireAt().truncatedTo(ChronoUnit.MILLIS));
        change.setPreviousDevices(targetDevices == null ? null : current.hwidDeviceLimit());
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
            if (matchesTarget(current, change)) {
                return setStatus(change.getId(), change.isRenewal() ? APPLIED : COMPLETED);
            }
            if (!matches(current, change.getPreviousExpiry())
                    || (change.getTargetDevices() != null
                        && !Objects.equals(current.hwidDeviceLimit(), change.getPreviousDevices())
                        && !(change.getDevices() > 0 && current.hwidDeviceLimit() == null
                            && Objects.equals(change.getPreviousDevices(), 0)))) {
                log.error("Remnawave state conflicts with subscription change {}", change.getId());
                return setStatus(change.getId(), MANUAL_REVIEW, "Remnawave state conflicts with recorded targets");
            }
        }

        if (change.isRenewal()) {
            var updated = panel.updateSubscription(subscription.remnawaveRef(), change.getTargetExpiry(), change.getTargetDevices());
            if (!matchesTarget(updated, change)) {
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

    private static boolean matchesTarget(RemnawaveUserResponse current, SubscriptionChange change) {
        return matches(current, change.getTargetExpiry())
                && (change.getTargetDevices() == null || Objects.equals(current.hwidDeviceLimit(), change.getTargetDevices()));
    }

    private static boolean matches(RemnawaveUserResponse current, Instant expiry) {
        return current != null && current.expireAt() != null
                && current.expireAt().truncatedTo(ChronoUnit.MILLIS).equals(expiry.truncatedTo(ChronoUnit.MILLIS));
    }

    private RemnawaveSubscription lockOwner(UUID accountId, UUID subscriptionId) {
        accounts.findByIdWithLock(accountId).orElseThrow(SubscriptionAccessException::new);
        var subscription = subscriptions.requireOwned(accountId, subscriptionId);
        apiVersion.select(subscription.remnawaveRef());
        return subscription;
    }

    private void requireNoActiveChange(UUID subscriptionId) {
        subscriptions.requireNoMerge(subscriptionId);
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

    private static AccessDays promoResult(SubscriptionChange change, boolean referral) {
        var status = change.isExpiryConfirmed() ? AccessDays.Status.APPLIED
                : change.getStatus() == MANUAL_REVIEW ? AccessDays.Status.MANUAL_REVIEW : AccessDays.Status.PENDING;
        return new AccessDays(change.getId(), change.getSubscriptionId(), change.getDays(), status, referral);
    }

    private static RenewalOperation renewalOperation(SubscriptionChange change) {
        return new RenewalOperation(change.getId(), change.getSubscriptionId(), change.getPrice(), change.getStatus(),
                change.getPurchaseId() != null, change.isExpiryConfirmed() ? change.getTargetExpiry() : null);
    }
}
