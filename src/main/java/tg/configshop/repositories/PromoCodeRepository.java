package tg.configshop.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import tg.configshop.constants.PromoCodeType;
import tg.configshop.dto.AdvertisingCode;
import tg.configshop.model.Account;
import tg.configshop.model.PromoCode;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PromoCodeRepository extends JpaRepository<PromoCode, UUID> {
    Optional<PromoCode> findByCode(String code);
    Optional<PromoCode> findByCodeIgnoreCase(String code);

    Page<PromoCode> findAllByType(PromoCodeType type, Pageable pageable);

    @Query(value = """
            select new tg.configshop.dto.AdvertisingCode(p.id, p.code, p.description, p.enabled, count(u.id))
            from PromoCode p left join PromoCodeUse u on u.promoCode = p
            where p.type = ADVERTISING
            group by p.id
            """, countQuery = "select count(p) from PromoCode p where p.type = ADVERTISING")
    Page<AdvertisingCode> advertisingCodes(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PromoCode p WHERE p.id = :id AND p.type = :type")
    Optional<PromoCode> findByIdAndTypeWithLock(UUID id, PromoCodeType type);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PromoCode p WHERE upper(p.code) = :code")
    Optional<PromoCode> findByCodeWithLock(String code);

    @Query("select p.type from PromoCode p where upper(p.code) = :code")
    Optional<PromoCodeType> findTypeByCode(String code);

    @Query("""
            select new tg.configshop.dto.ReferralOverview$Code(p.code, count(u.id))
            from PromoCode p left join PromoCodeUse u on u.promoCode = p
            where p.referrer.id = :owner and p.type = REFERRAL
            group by p.id, p.code, p.createdAt order by p.createdAt, p.code
            """)
    List<tg.configshop.dto.ReferralOverview.Code> activationCounts(UUID owner);

    @Query("SELECT p.code FROM PromoCode p WHERE p.referrer = :referrer AND p.type = REFERRAL")
    List<String> findCodesByReferrer(Account referrer);
}
