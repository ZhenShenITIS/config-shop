package tg.configshop.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import tg.configshop.constants.PromoCodeType;
import tg.configshop.model.Account;
import tg.configshop.model.PromoCode;
import tg.configshop.model.PromoCodeUse;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface PromoCodeUseRepository extends JpaRepository<PromoCodeUse, UUID> {
    Optional<PromoCodeUse> findByPromoCodeAndAccount(PromoCode promoCode, Account account);
    boolean existsByPromoCodeAndAccount(PromoCode promoCode, Account account);
    boolean existsByAccountAndPromoCode_TypeIn(Account account, Collection<PromoCodeType> types);
    boolean existsByAccount_IdInAndPromoCode_Type(Collection<UUID> accountIds, PromoCodeType type);

    Page<PromoCodeUse> findByPromoCode_IdAndPromoCode_Type(UUID id, PromoCodeType type, Pageable page);
}
