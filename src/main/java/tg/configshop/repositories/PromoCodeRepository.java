package tg.configshop.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import tg.configshop.model.Account;
import tg.configshop.model.PromoCode;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PromoCodeRepository extends JpaRepository<PromoCode, UUID> {
    Optional<PromoCode> findByCode(String code);
    Optional<PromoCode> findByCodeIgnoreCase(String code);

    Page<PromoCode> findAllByIsReferralFalse(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PromoCode p WHERE p.id = :id AND p.isReferral = false")
    Optional<PromoCode> findRegularByIdWithLock(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PromoCode p WHERE upper(p.code) = :code")
    Optional<PromoCode> findByCodeWithLock(String code);

    @Query("select p.isReferral from PromoCode p where upper(p.code) = :code")
    Optional<Boolean> referralFlag(String code);

    @Query("""
            select new tg.configshop.dto.ReferralOverview$Code(p.code, count(u.id))
            from PromoCode p left join PromoCodeUse u on u.promoCode = p
            where p.referrer.id = :owner and p.isReferral = true
            group by p.id, p.code, p.createdAt order by p.createdAt, p.code
            """)
    List<tg.configshop.dto.ReferralOverview.Code> activationCounts(UUID owner);

    @Query("SELECT p.code FROM PromoCode p WHERE p.referrer = :referrer AND p.isReferral = true")
    List<String> findCodesByReferrer(Account referrer);
}
