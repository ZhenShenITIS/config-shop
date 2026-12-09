package tg.configshop.services.impl;

import tg.configshop.services.BalanceService;
import tg.configshop.repositories.AccountRepository;
import tg.configshop.model.Account;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.constants.TopUpSource;
import tg.configshop.dto.PromoActivation;
import tg.configshop.exceptions.promocode.CyclicReferralException;
import tg.configshop.exceptions.promocode.InvalidSymbolsPromoException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.PromoCodeEndedException;
import tg.configshop.exceptions.promocode.PromoCodeNotFoundException;
import tg.configshop.exceptions.promocode.PromoSubscriptionRequiredException;
import tg.configshop.exceptions.promocode.ReferralPromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.SelfReferralException;
import tg.configshop.exceptions.promocode.TooManyReferralPromoException;
import tg.configshop.model.PromoCode;
import tg.configshop.model.PromoCodeUse;
import tg.configshop.model.TopUp;
import tg.configshop.repositories.PromoCodeRepository;
import tg.configshop.repositories.PromoCodeUseRepository;
import tg.configshop.repositories.ReferralRepository;
import tg.configshop.services.PromoCodeService;
import tg.configshop.services.ReferralService;
import tg.configshop.services.SubscriptionChangeService;
import tg.configshop.util.StringUtil;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PromoCodeServiceImpl implements PromoCodeService {
    private final PromoCodeRepository promoCodeRepository;
    private final PromoCodeUseRepository promoCodeUseRepository;
    private final ReferralService referralService;
    private final BalanceService balanceService;
    private final AccountRepository accountRepository;
    private final ReferralRepository referralRepository;
    private final SubscriptionChangeService subscriptionChanges;

    private final int MAX_USES_REFERRAL_CODE = 10000;
    private final long AMOUNT_REFERRAL_CODE = 100;

    @Override
    @Transactional
    public PromoActivation activatePromoCode(String code, UUID accountId) {
        return activate(code, accountId, null, true);
    }

    @Override
    @Transactional
    public PromoActivation activatePromoCode(String code, UUID accountId, UUID subscriptionId) {
        return activate(code, accountId, subscriptionId, true);
    }

    @Override
    @Transactional
    public PromoActivation activateRegularPromoCode(String code, UUID accountId, UUID subscriptionId) {
        return activate(code, accountId, subscriptionId, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PromoActivation.AccessDays> activationStatus(UUID operationId, UUID accountId) {
        return subscriptionChanges.promoStatus(operationId, accountId);
    }

    private PromoActivation activate(String code, UUID accountId, UUID subscriptionId, boolean allowReferral) {
        Account user = accountRepository.findByIdWithLock(accountId).orElseThrow();
        PromoCode promoCode = getPromoCode(code.trim().toUpperCase(Locale.ROOT));
        if (promoCode.getIsReferral() && !allowReferral) {
            throw new PromoCodeNotFoundException();
        }
        if (promoCode.getAccessDays() != null) {
            return activateDays(promoCode, user, subscriptionId);
        }
        checkReferralConditions(promoCode, user);
        checkBasicConditions(promoCode, user);
        createTopUp(promoCode, user);
        recordUse(promoCode, user);
        setReferralIfPromoIsReferral(promoCode, user);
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
        // Share the activation ID with the queued extension. Account merges can remove duplicate use records.
        var use = recordUse(promoCode, user);
        return subscriptionChanges.reservePromo(use.getId(), user.getId(), subscriptionId, promoCode.getId(),
                promoCode.getAccessDays());
    }

    @Override
    @Transactional
    public void createPromoCode(PromoCode promoCode) throws PromoCodeAlreadyExistException {
        if (promoCodeRepository.findByCode(promoCode.getCode()).isPresent()) {
            throw new PromoCodeAlreadyExistException();
        }
        promoCodeRepository.save(promoCode);
    }

    @Override
    @Transactional
    public void createReferralPromoCode(String code, java.util.UUID accountId) throws TooManyReferralPromoException, PromoCodeAlreadyExistException, InvalidSymbolsPromoException {
        String upperCode = code.toUpperCase().trim();

        StringUtil.validateCodeFormat(upperCode);

        if (promoCodeRepository.findByCode(upperCode).isPresent()) {
            throw new PromoCodeAlreadyExistException();
        }

        if (promoCodeRepository.findCodesByReferrer(accountRepository.findByIdWithLock(accountId).orElseThrow()).size() >= 10) {
            throw new TooManyReferralPromoException();
        }

        promoCodeRepository.save(PromoCode
                .builder()
                        .isReferral(true)
                        .referrer(accountRepository.findByIdWithLock(accountId).orElseThrow())
                        .maxUses(MAX_USES_REFERRAL_CODE)
                        .amount(AMOUNT_REFERRAL_CODE)
                        .code(upperCode)
                .build());
    }

    private PromoCode getPromoCode (String code) {
        return promoCodeRepository.findByCodeWithLock(code)
                .orElseThrow(() -> new PromoCodeNotFoundException());
    }

    private void checkReferralConditions(PromoCode promoCode, Account account) {
        if (promoCode.getIsReferral()) {
            Account promoOwner = promoCode.getReferrer();

            if (promoOwner != null && promoOwner.getId().equals(account.getId())) {
                throw new SelfReferralException();
            }

            if (promoCodeUseRepository.existsByAccountAndPromoCode_IsReferralTrue(account)) {
                throw new ReferralPromoCodeAlreadyUsedException();
            }

            if (promoOwner != null) {
                boolean isCycle = referralRepository.isAccountAncestorOf(account.getId(), promoOwner.getId());
                if (isCycle) {
                    throw new CyclicReferralException();
                }
            }
        }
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

    private void setReferralIfPromoIsReferral (PromoCode promoCode, Account account) {
        if (promoCode.getIsReferral() && promoCode.getReferrer() != null) {
            referralService.createReferral(promoCode.getReferrer().getId(), account.getId());
        }
    }

    private void createTopUp (PromoCode promoCode, Account user) {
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
