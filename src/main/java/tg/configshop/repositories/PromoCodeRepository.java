package tg.configshop.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import tg.configshop.model.Account;
import java.util.UUID;
import tg.configshop.model.PromoCode;

import java.util.List;
import java.util.Optional;

public interface PromoCodeRepository extends JpaRepository<PromoCode, UUID> {
    List<PromoCode> findAllByReferrer(Account referrer);

    Optional<PromoCode> findByCode(String code);
    Optional<PromoCode> findByCodeIgnoreCase(String code);

    Page<PromoCode> findAllByIsReferralFalse(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PromoCode p WHERE p.id = :id AND p.isReferral = false")
    Optional<PromoCode> findRegularByIdWithLock(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PromoCode p WHERE p.code = :code")
    Optional<PromoCode> findByCodeWithLock(String code);

    @Query("SELECT p.code FROM PromoCode p WHERE p.referrer = :referrer")
    List<String> findCodesByReferrer(Account referrer);
}
