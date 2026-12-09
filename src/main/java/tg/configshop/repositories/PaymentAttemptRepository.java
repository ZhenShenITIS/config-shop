package tg.configshop.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import tg.configshop.constants.PaymentProvider;
import tg.configshop.external_api.pay.constants.PaymentStatus;
import tg.configshop.model.PaymentAttempt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {
    String SNAPSHOT = """
            SELECT p.id AS id, p.requestId AS requestId, p.provider AS provider,
                   p.transactionId AS providerPaymentId, p.account.id AS accountId,
                   p.createdAt AS createdAt, p.updatedAt AS updatedAt, p.status AS status FROM PaymentAttempt p
            """;
    String PENDING = SNAPSHOT + """
            WHERE p.createdAt <= :createdBefore AND (
                (p.status = tg.configshop.external_api.pay.constants.PaymentStatus.PENDING
                    AND NOT EXISTS (SELECT t.id FROM TopUp t WHERE t.paymentAttempt.id = p.id))
                OR (p.provider = tg.configshop.constants.PaymentProvider.YOOKASSA
                    AND p.status IN (tg.configshop.external_api.pay.constants.PaymentStatus.CREATING,
                                     tg.configshop.external_api.pay.constants.PaymentStatus.CREATION_UNCERTAIN))
            )
            """;

    @Query(SNAPSHOT + " WHERE p.provider = :provider AND p.transactionId = :id")
    Optional<PaymentSnapshot> findForCheck(PaymentProvider provider, String id);

    @Query(SNAPSHOT + " WHERE p.requestId = :requestId")
    Optional<PaymentSnapshot> findForRequest(UUID requestId);

    Optional<PaymentAttempt> findByRequestIdAndAccount_Id(UUID requestId, UUID accountId);

    @Modifying
    @Query(value = """
            INSERT INTO platega_payments (account_id, request_id, amount, currency, payment_method, status, provider, return_url)
            VALUES (:accountId, :requestId, :amount, 'RUB', :method, 'CREATING', :provider, :returnUrl)
            ON CONFLICT (request_id) DO NOTHING
            """, nativeQuery = true)
    int reserve(UUID accountId, UUID requestId, long amount, String method, String provider, String returnUrl);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PaymentAttempt p WHERE p.requestId = :requestId")
    Optional<PaymentAttempt> findByRequestIdWithLock(UUID requestId);

    @Query("SELECT p.account.id FROM PaymentAttempt p WHERE p.requestId = :requestId")
    Optional<UUID> findOwnerByRequestId(UUID requestId);

    @Query(PENDING + " ORDER BY p.createdAt, p.id")
    List<PaymentSnapshot> findPending(Instant createdBefore, Pageable pageable);

    @Query(PENDING + """
            AND (p.createdAt > :afterCreatedAt OR (p.createdAt = :afterCreatedAt AND p.id > :afterId))
            ORDER BY p.createdAt, p.id
            """)
    List<PaymentSnapshot> findPendingAfter(Instant createdBefore, Instant afterCreatedAt, UUID afterId, Pageable pageable);

    interface PaymentSnapshot {
        UUID getId();
        UUID getRequestId();
        PaymentProvider getProvider();
        String getProviderPaymentId();
        UUID getAccountId();
        Instant getCreatedAt();
        Instant getUpdatedAt();
        PaymentStatus getStatus();
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PaymentAttempt p WHERE p.provider = :provider AND p.transactionId = :id")
    Optional<PaymentAttempt> findByProviderIdWithLock(PaymentProvider provider, String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PaymentAttempt p WHERE p.id = :id")
    Optional<PaymentAttempt> findInternalByIdWithLock(UUID id);
}
