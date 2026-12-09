package tg.configshop.repositories;

import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import tg.configshop.model.Account;
import java.math.BigDecimal;
import java.util.*;
public interface AccountRepository extends JpaRepository<Account, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdWithLock(UUID id);

    @Query("select a.subscriptionPriceRate from Account a where a.id = :id")
    BigDecimal subscriptionPriceRate(UUID id);

    @Query("select a.trafficPackageRate from Account a where a.id = :id")
    BigDecimal trafficPackageRate(UUID id);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM bot_users WHERE account_id = :accountId)
               AND EXISTS (SELECT 1 FROM web_users WHERE account_id = :accountId)
            """, nativeQuery = true)
    boolean hasLinkedProfiles(UUID accountId);
}
