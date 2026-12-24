package tg.configshop.services.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.constants.PromoCodeType;
import tg.configshop.constants.TopUpSource;
import tg.configshop.dto.ReferralOverview;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.exceptions.promocode.TooManyReferralPromoException;
import tg.configshop.model.PromoCode;
import tg.configshop.repositories.*;
import tg.configshop.services.BalanceService;
import tg.configshop.services.ReferralService;
import tg.configshop.util.StringUtil;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ReferralServiceImpl implements ReferralService {
    private final ReferralRepository referrals;
    private final AccountRepository accounts;
    private final PromoCodeRepository codes;
    private final TopUpRepository topUps;
    private final WithdrawalRepository withdrawals;
    private final BalanceService balance;

    @Override
    @Transactional
    public void createReferralCode(UUID accountId) {
        create(accountId, "REF_" + UUID.randomUUID().toString().substring(0, 13).toUpperCase(Locale.ROOT), true);
    }

    @Override
    @Transactional
    public String createReferralCode(UUID accountId, String rawCode) {
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        StringUtil.validateCodeFormat(code);
        return create(accountId, code, false);
    }

    private String create(UUID accountId, String code, boolean automatic) {
        var owner = accounts.findByIdWithLock(accountId).orElseThrow();
        var existing = codes.findCodesByReferrer(owner);
        if (automatic && !existing.isEmpty()) return existing.getFirst();
        if (existing.size() >= 10) throw new TooManyReferralPromoException();
        try {
            codes.saveAndFlush(PromoCode.builder().code(code).type(PromoCodeType.REFERRAL).referrer(owner)
                    .accessDays(PromoCodeType.REGISTRATION_BONUS_DAYS).maxUses(automatic ? 1000 : 10000).build());
        } catch (DataIntegrityViolationException e) {
            throw new PromoCodeAlreadyExistException();
        }
        return code;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReferralOverview getOverview(UUID accountId) {
        var owner = accounts.findById(accountId).orElseThrow();
        var levels = referrals.totals(accountId).stream().map(t ->
                new ReferralOverview.Level(t.getLvl(), t.getMembers(), t.getEarned(), switch (t.getLvl()) {
                    case 1 -> owner.getReferralPercentage1lvl();
                    case 2 -> owner.getReferralPercentage2lvl();
                    case 3 -> owner.getReferralPercentage3lvl();
                    default -> throw new IllegalStateException("Unknown referral level");
                })).toList();
        return new ReferralOverview(levels, codes.activationCounts(accountId), getAvailableSumToWithdraw(accountId));
    }

    @Override
    @Transactional(readOnly = true)
    public long getAvailableSumToWithdraw(UUID accountId) {
        long earned = topUps.getSumByAccountIdAndSource(accountId, TopUpSource.REFERRAL);
        long consumed = withdrawals.sumConsumedReferralBalance(accountId);
        return Math.max(0, Math.min(earned - consumed, balance.balance(accountId)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> getReferrerId(UUID accountId) {
        return referrals.findByReferral_Id(accountId).map(r -> r.getReferrer().getId());
    }
}
