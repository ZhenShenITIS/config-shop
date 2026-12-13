package tg.configshop.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tg.configshop.constants.WithdrawalStatus;
import tg.configshop.model.Withdrawal;

import java.util.*;

public interface WithdrawalRepository extends JpaRepository<Withdrawal, UUID> {
    Optional<Withdrawal> findByAccount_IdAndRequestId(UUID accountId, UUID requestId);
    List<Withdrawal> findByAccount_IdAndStatusOrderByCreatedAtDesc(UUID accountId, WithdrawalStatus status);

    @Query("""
    SELECT COALESCE(SUM(w.amount), 0)
    FROM Withdrawal w
    WHERE w.account.id = :accountId
      AND w.status IN ('DONE', 'IN_PROGRESS')
    """)
    Long sumConsumedReferralBalance(@Param("accountId") UUID accountId);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select w from Withdrawal w where w.id = :id")
    Optional<Withdrawal> findByIdWithLock(UUID id);
}
