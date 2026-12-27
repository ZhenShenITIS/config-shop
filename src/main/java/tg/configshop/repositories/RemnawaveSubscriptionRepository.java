package tg.configshop.repositories;

import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.model.RemnawaveSubscription;
import java.util.*;
public interface RemnawaveSubscriptionRepository extends JpaRepository<RemnawaveSubscription, UUID> {
    @Query("select s from RemnawaveSubscription s where s.account.id = :accountId and not s.archived order by s.createdAt, s.id")
    List<RemnawaveSubscription> findByAccount_IdOrderByCreatedAtAscIdAsc(UUID accountId);
    @Query(value = "select exists(select 1 from subscription_merges where target_id = :id and status <> 'COMPLETED')", nativeQuery = true)
    boolean mergePending(UUID id);
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM subscription_merges
                WHERE source_id = :id OR (target_id = :id AND combine AND status IN ('PENDING','PREPARED')))
            """, nativeQuery = true)
    boolean webhookBlocked(UUID id);
    @Query("select count(s) > 0 from RemnawaveSubscription s where s.account.id = :accountId and not s.archived")
    boolean existsByAccount_Id(UUID accountId);
    @Query("select s from RemnawaveSubscription s where s.id = :subscriptionId and s.account.id = :accountId and not s.archived")
    Optional<RemnawaveSubscription> findByIdAndAccount_Id(UUID subscriptionId, UUID accountId);
    Optional<RemnawaveSubscription> findByRemnawaveId(Long remnawaveId);
    Optional<RemnawaveSubscription> findByRemnawaveUuid(String remnawaveUuid);
    List<RemnawaveSubscription> findAllByRemnawaveIdIsNullOrderByIdAsc();
    long countByRemnawaveIdIsNull();
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from RemnawaveSubscription s where s.remnawaveId = :remnawaveId")
    Optional<RemnawaveSubscription> findByRemnawaveIdWithLock(Long remnawaveId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from RemnawaveSubscription s where s.remnawaveUuid = :remnawaveUuid")
    Optional<RemnawaveSubscription> findByRemnawaveUuidWithLock(String remnawaveUuid);
    @Modifying @Transactional
    @Query("update RemnawaveSubscription s set s.shortId = :shortId where s.id = :id and s.account.id = :accountId and not s.archived")
    int updateShortId(UUID id, UUID accountId, String shortId);

    @Modifying @Transactional
    @Query("update RemnawaveSubscription s set s.remnawaveId = :remnawaveId where s.id = :id and s.remnawaveId is null")
    int updateRemnawaveId(UUID id, Long remnawaveId);
}
