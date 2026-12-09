package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.exceptions.promocode.PromoCodeNotFoundException;
import tg.configshop.model.PromoCode;
import tg.configshop.repositories.PromoCodeRepository;
import tg.configshop.repositories.PromoCodeUseRepository;
import tg.configshop.util.StringUtil;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminPromoCodeService {
    private final PromoCodeService promoCodes;
    private final PromoCodeRepository codes;
    private final PromoCodeUseRepository uses;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Promo> list(int page) {
        return codes.findAllByIsReferralFalse(pageRequest(page)).map(Promo::from);
    }

    @Transactional
    public Promo create(String rawCode, Long amount, Integer days, Integer maxUses, Instant expiresAt) {
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        StringUtil.validateCodeFormat(code);
        if ((amount == null) == (days == null) || (amount != null && amount < 1) || (days != null && days < 1)
                || (maxUses != null && maxUses < 1) || (expiresAt != null && !expiresAt.isAfter(Instant.now()))) {
            throw new IllegalArgumentException("Invalid promo reward or limits");
        }
        var promo = PromoCode.builder().code(code).amount(amount).accessDays(days).maxUses(maxUses)
                .expiresAt(expiresAt).build();
        try {
            promoCodes.createPromoCode(promo);
            codes.flush();
        } catch (DataIntegrityViolationException e) {
            throw new PromoCodeAlreadyExistException();
        }
        return Promo.from(promo);
    }

    @Transactional
    public Promo setEnabled(UUID id, boolean enabled) {
        var promo = codes.findRegularByIdWithLock(id).orElseThrow(PromoCodeNotFoundException::new);
        promo.setEnabled(enabled);
        return Promo.from(promo);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Use> uses(UUID id, int page) {
        return uses.findByPromoCode_IdAndPromoCode_IsReferralFalse(id, pageRequest(page))
                .map(use -> new Use(use.getAccount().getId(), use.getCreatedAt()));
    }

    private static PageRequest pageRequest(int page) {
        return PageRequest.of(page, 20, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
    }

    public record Promo(UUID id, String code, Long amount, Integer days, Integer maxUses, int currentUses,
                        Instant expiresAt, boolean enabled) {
        static Promo from(PromoCode code) {
            return new Promo(code.getId(), code.getCode(), code.getAmount(), code.getAccessDays(), code.getMaxUses(),
                    code.getCurrentUses(), code.getExpiresAt(), code.isEnabled());
        }
    }

    public record Use(UUID accountId, Instant createdAt) { }
}
