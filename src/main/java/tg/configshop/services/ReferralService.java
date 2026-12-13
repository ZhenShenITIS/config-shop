package tg.configshop.services;

import tg.configshop.dto.ReferralOverview;
import java.util.Optional;
import java.util.UUID;

public interface ReferralService {
    void createReferralCode(UUID accountId);
    String createReferralCode(UUID accountId, String code);
    ReferralOverview getOverview(UUID accountId);
    Optional<UUID> getReferrerId(UUID accountId);
    long getAvailableSumToWithdraw(UUID accountId);
}
