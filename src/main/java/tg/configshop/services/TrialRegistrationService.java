package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class TrialRegistrationService {
    private final RegistrationService registration;
    private final ReferralService referrals;
    private final PromoCodeService promos;

    public enum PromoResult { NONE, PENDING, APPLIED, MANUAL_REVIEW, REJECTED }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PromoResult start(UUID accountId, String referralCode) {
        referrals.createReferralCode(accountId);
        var trial = registration.createTrialSubscription(accountId);
        if (referralCode == null || referralCode.isBlank()) return PromoResult.NONE;
        try {
            var days = promos.activateRegistrationPromo(referralCode, accountId, trial.id());
            return switch (days.status()) {
                case PENDING -> PromoResult.PENDING;
                case APPLIED -> PromoResult.APPLIED;
                case MANUAL_REVIEW -> PromoResult.MANUAL_REVIEW;
            };
        } catch (RuntimeException e) {
            // The email and trial are already committed. A failed redemption must not undo either.
            log.warn("Registration promo could not be applied: {}", e.getClass().getSimpleName());
            return PromoResult.REJECTED;
        }
    }
}
