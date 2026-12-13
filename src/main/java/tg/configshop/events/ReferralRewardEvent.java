package tg.configshop.events;

import java.util.UUID;

public record ReferralRewardEvent(UUID referrerAccountId, long rewardAmount, int level) {}
