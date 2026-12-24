package tg.configshop.services.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.constants.PromoCodeType;
import tg.configshop.constants.TopUpSource;
import tg.configshop.dto.PromoActivation;
import tg.configshop.events.ReferralCreatedEvent;
import tg.configshop.exceptions.promocode.CyclicReferralException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.PromoCodeEndedException;
import tg.configshop.exceptions.promocode.PromoCodeNotFoundException;
import tg.configshop.exceptions.promocode.PromoSubscriptionRequiredException;
import tg.configshop.exceptions.promocode.ReferralPromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.SelfReferralException;
import tg.configshop.model.Account;
import tg.configshop.model.PromoCode;
import tg.configshop.model.PromoCodeUse;
import tg.configshop.model.Referral;
import tg.configshop.model.TopUp;
import tg.configshop.repositories.AccountRepository;
import tg.configshop.repositories.PromoCodeRepository;
import tg.configshop.repositories.PromoCodeUseRepository;
import tg.configshop.repositories.ReferralRepository;
import tg.configshop.services.BalanceService;
import tg.configshop.services.PromoCodeService;
import tg.configshop.services.SubscriptionChangeService;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PromoCodeServiceImpl implements PromoCodeService {
    private final PromoCodeRepository promoCodeRepository;
    private final PromoCodeUseRepository promoCodeUseRepository;
    private final ApplicationEventPublisher events;
    private final BalanceService balanceService;
    private final AccountRepository accountRepository;
    private final ReferralRepository referralRepository;
    private final SubscriptionChangeService subscriptionChanges;

    @Override
    @Transactional
    public PromoActivation activatePromoCode(String code, UUID accountId) {
        return activate(code, accountId, null, false);
    }

    @Override
    @Transactional
    public PromoActivation activatePromoCode(String code, UUID accountId, UUID subscriptionId) {
        return activate(code, accountId, subscriptionId, false);
    }

    @Override
    @Transactional
    public PromoActivation.AccessDays activateRegistrationPromo(String code, UUID accountId, UUID subscriptionId) {
        if (activate(code, accountId, subscriptionId, true) instanceof PromoActivation.AccessDays days) return days;
        throw new IllegalStateException("Registration code must grant access days");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PromoActivation.AccessDays> activationStatus(UUID operationId, UUID accountId) {
        return subscriptionChanges.promoStatus(operationId, accountId);
    }

    private PromoActivation activate(String code, UUID accountId, UUID subscriptionId, boolean registration) {
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        var type = promoCodeRepository.findTypeByCode(normalized).orElseThrow(PromoCodeNotFoundException::new);
        if (registration && !PromoCodeType.REGISTRATION_CODES.contains(type)) throw new PromoCodeNotFoundException();
        // Serialize ancestor checks and writes with other activations and account merges.
        if (type == PromoCodeType.REFERRAL) referralRepository.lockTree();
        Account user = accountRepository.findByIdWithLock(accountId).orElseThrow();
        PromoCode promoCode = getPromoCode(normalized);
        if (promoCode.getAccessDays() != null) {
            return activateDays(promoCode, user, subscriptionId);
        }
        checkBasicConditions(promoCode, user);
        createTopUp(promoCode, user);
        recordUse(promoCode, user);
        return new PromoActivation.Balance(promoCode.getAmount());
    }

    private PromoActivation.AccessDays activateDays(PromoCode promoCode, Account user, UUID subscriptionId) {
        if (subscriptionId == null) {
            throw new PromoSubscriptionRequiredException();
        }
        var previousUse = promoCodeUseRepository.findByPromoCodeAndAccount(promoCode, user);
        if (previousUse.isPresent()) {
            return subscriptionChanges.promoStatus(previousUse.get().getId(), user.getId())
                    .filter(result -> result.subscriptionId().equals(subscriptionId))
                    .orElseThrow(PromoCodeAlreadyUsedException::new);
        }
        checkUseLimit(promoCode);
        boolean referral = promoCode.getType() == PromoCodeType.REFERRAL;
        if (referral && promoCode.getReferrer().getId().equals(user.getId())) throw new SelfReferralException();
        if (PromoCodeType.REGISTRATION_CODES.contains(promoCode.getType())) {
            if (referralRepository.findByReferral_Id(user.getId()).isPresent()
                    || promoCodeUseRepository.existsByAccountAndPromoCode_TypeIn(user, PromoCodeType.REGISTRATION_CODES)) {
                throw new ReferralPromoCodeAlreadyUsedException();
            }
        }
        if (referral && referralRepository.isAccountAncestorOf(user.getId(), promoCode.getReferrer().getId())) {
            throw new CyclicReferralException();
        }
        // Share the activation ID with the queued extension. Account merges can remove duplicate use records.
        var use = recordUse(promoCode, user);
        var result = subscriptionChanges.reservePromo(use.getId(), user.getId(), subscriptionId, promoCode.getId(),
                promoCode.getAccessDays(), referral);
        if (referral) {
            var owner = promoCode.getReferrer();
            referralRepository.save(Referral.builder().referrer(owner).referral(user).build());
            events.publishEvent(new ReferralCreatedEvent(owner.getId()));
        }
        return result;
    }

    @Override
    @Transactional
    public void createPromoCode(PromoCode promoCode) throws PromoCodeAlreadyExistException {
        if (promoCodeRepository.findByCodeIgnoreCase(promoCode.getCode()).isPresent()) {
            throw new PromoCodeAlreadyExistException();
        }
        promoCodeRepository.save(promoCode);
    }

    private PromoCode getPromoCode(String code) {
        return promoCodeRepository.findByCodeWithLock(code)
                .orElseThrow(() -> new PromoCodeNotFoundException());
    }

    private void checkBasicConditions(PromoCode promoCode, Account user) {
        checkUseLimit(promoCode);
        if (promoCodeUseRepository.existsByPromoCodeAndAccount(promoCode, user)) {
            throw new PromoCodeAlreadyUsedException();
        }
    }

    private void checkUseLimit(PromoCode promoCode) {
        if (!promoCode.isEnabled() || (promoCode.getExpiresAt() != null && !promoCode.getExpiresAt().isAfter(Instant.now()))
                || (promoCode.getMaxUses() != null && promoCode.getCurrentUses() >= promoCode.getMaxUses())) {
            throw new PromoCodeEndedException();
        }
    }

    private void createTopUp(PromoCode promoCode, Account user) {
        TopUp topUp = TopUp.builder()
                .account(user)
                .value(promoCode.getAmount())
                .topUpSource(TopUpSource.PROMO_CODE)
                .promoCode(promoCode)
                .createdAt(Instant.now())
                .build();
        balanceService.credit(topUp);
    }

    private PromoCodeUse recordUse(PromoCode promoCode, Account user) {
        promoCode.setCurrentUses(promoCode.getCurrentUses() + 1);
        return promoCodeUseRepository.save(PromoCodeUse.builder()
                .promoCode(promoCode)
                .account(user)
                .build());
    }
}
