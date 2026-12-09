package tg.configshop.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import tg.configshop.model.Account;
import java.util.UUID;
import tg.configshop.model.PromoCode;
import tg.configshop.model.PromoCodeUse;

import java.util.Optional;

public interface PromoCodeUseRepository extends JpaRepository<PromoCodeUse, UUID> {
    Optional<PromoCodeUse> findByPromoCodeAndAccount(PromoCode promoCode, Account account);
    boolean existsByPromoCodeAndAccount(PromoCode promoCode, Account account);
    boolean existsByAccountAndPromoCode_IsReferralTrue(Account account);

    Page<PromoCodeUse> findByPromoCode_IdAndPromoCode_IsReferralFalse(UUID id, Pageable page);

    @Query(value = """
    SELECT pcu.promoCode
    FROM PromoCodeUse pcu
    WHERE pcu.account.id = :accountId
        AND pcu.promoCode.isReferral = true
    """)
    Optional<PromoCode> findReferralPromoUse(UUID accountId);
}
