package tg.configshop.repositories;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import tg.configshop.constants.SubscriptionChangeStatus;
import tg.configshop.model.SubscriptionChange;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionChangeRepository extends JpaRepository<SubscriptionChange, UUID> {
    @Query("select (p.type = REFERRAL) from PromoCode p where p.id = :promoCodeId")
    boolean isReferral(UUID promoCodeId);

    boolean existsBySubscriptionIdAndStatusIn(UUID subscriptionId, Collection<SubscriptionChangeStatus> statuses);

    @Modifying
    @Query(value = """
            INSERT INTO subscription_changes (id, subscription_id, days, devices, price, expected_expiry, initial_purchase, status, next_attempt_at)
            VALUES (:id, :subscriptionId, :days, :devices, :price, :expectedExpiry, :initialPurchase, 'PREPARING', :now)
            ON CONFLICT (id) DO NOTHING
            """, nativeQuery = true)
    void reserveRenewal(UUID id, UUID subscriptionId, int days, int devices, long price, Instant expectedExpiry,
                        boolean initialPurchase, Instant now);

    @Query("""
            SELECT change FROM SubscriptionChange change, RemnawaveSubscription subscription
            WHERE change.id = :id AND change.days > 0 AND change.promoCodeId IS NULL
              AND change.subscriptionId = :subscriptionId AND subscription.id = change.subscriptionId
              AND subscription.account.id = :accountId and not subscription.archived
            """)
    Optional<SubscriptionChange> findOwnedRenewal(UUID id, UUID subscriptionId, UUID accountId);

    @Query("""
            SELECT change FROM SubscriptionChange change, RemnawaveSubscription subscription
            WHERE change.id = :id AND change.initialPurchase = true
              AND subscription.id = change.subscriptionId AND subscription.account.id = :accountId and not subscription.archived
            """)
    Optional<SubscriptionChange> findOwnedInitialPurchase(UUID id, UUID accountId);

    @Query("""
            SELECT change FROM SubscriptionChange change, RemnawaveSubscription subscription
            WHERE change.id = :id AND change.promoCodeId IS NOT NULL
              AND subscription.id = change.subscriptionId AND subscription.account.id = :accountId and not subscription.archived
            """)
    Optional<SubscriptionChange> findOwnedPromo(UUID id, UUID accountId);

    @Query("""
            SELECT change FROM SubscriptionChange change
            WHERE change.status IN :statuses AND change.nextAttemptAt <= :now
            ORDER BY change.nextAttemptAt, change.id
            """)
    List<SubscriptionChange> findDue(Collection<SubscriptionChangeStatus> statuses, Instant now, Pageable page);
}
