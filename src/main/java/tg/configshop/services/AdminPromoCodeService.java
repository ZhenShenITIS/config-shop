package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.constants.PromoCodeType;
import tg.configshop.dto.AdvertisingCode;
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
        return codes.findAllByType(PromoCodeType.REGULAR, pageRequest(page)).map(Promo::from);
    }

    @Transactional
    public Promo create(String rawCode, Long amount, Integer days, Integer maxUses, Instant expiresAt) {
        if ((amount == null) == (days == null) || (amount != null && amount < 1) || (days != null && days < 1)
                || (maxUses != null && maxUses < 1) || (expiresAt != null && !expiresAt.isAfter(Instant.now()))) {
            throw new IllegalArgumentException("Invalid promo reward or limits");
        }
        var promo = PromoCode.builder().code(normalize(rawCode)).amount(amount).accessDays(days).maxUses(maxUses)
                .expiresAt(expiresAt).build();
        save(promo);
        return Promo.from(promo);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<AdvertisingCode> advertisingCodes(int page) {
        return codes.advertisingCodes(pageRequest(page));
    }

    @Transactional
    public AdvertisingCode createAdvertisingCode(String rawCode, String description) {
        String placement = description == null || description.isBlank() ? null : description.strip();
        if (placement != null && placement.length() > 255) throw new IllegalArgumentException("Invalid placement");
        var promo = PromoCode.builder().code(normalize(rawCode)).type(PromoCodeType.ADVERTISING)
                .accessDays(PromoCodeType.REGISTRATION_BONUS_DAYS).description(placement).build();
        save(promo);
        return new AdvertisingCode(promo.getId(), promo.getCode(), placement, promo.isEnabled(), 0);
    }

    private static String normalize(String rawCode) {
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        StringUtil.validateCodeFormat(code);
        return code;
    }

    private void save(PromoCode promo) {
        try {
            promoCodes.createPromoCode(promo);
            codes.flush();
        } catch (DataIntegrityViolationException e) {
            throw new PromoCodeAlreadyExistException();
        }
    }

    @Transactional
    public Promo setEnabled(UUID id, boolean enabled) {
        return Promo.from(setEnabled(id, PromoCodeType.REGULAR, enabled));
    }

    @Transactional
    public void setAdvertisingEnabled(UUID id, boolean enabled) {
        setEnabled(id, PromoCodeType.ADVERTISING, enabled);
    }

    private PromoCode setEnabled(UUID id, PromoCodeType type, boolean enabled) {
        var promo = codes.findByIdAndTypeWithLock(id, type).orElseThrow(PromoCodeNotFoundException::new);
        promo.setEnabled(enabled);
        return promo;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Use> uses(UUID id, int page) {
        return uses.findByPromoCode_IdAndPromoCode_Type(id, PromoCodeType.REGULAR, pageRequest(page))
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
