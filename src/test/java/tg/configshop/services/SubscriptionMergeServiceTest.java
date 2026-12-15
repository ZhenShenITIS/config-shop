package tg.configshop.services;

import org.junit.jupiter.api.Test;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.external_api.remnawave.dto.user.UserTraffic;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static tg.configshop.services.SubscriptionMergeService.calculate;

class SubscriptionMergeServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");

    private RemnawaveUserResponse user(long remainingMillis, long limit, long used) {
        return RemnawaveUserResponse.builder().expireAt(NOW.plusMillis(remainingMillis))
                .trafficLimitBytes(limit).userTraffic(new UserTraffic(used, used)).build();
    }

    @Test void addsExactDurationAndOnlyUnusedTrafficWithoutResettingPrimaryUsage() {
        var goal = calculate(user(5001, 200, 80), user(8062, 300, 30), NOW);
        assertEquals(NOW.plusMillis(13063), goal.expiry());
        assertEquals(470, goal.limit());
    }

    @Test void expiredAndExhaustedSubscriptionCannotReduceAccess() {
        var goal = calculate(user(-1000, 100, 50), user(-500, 300, 333), NOW);
        assertEquals(NOW.minusMillis(1000), goal.expiry());
        assertEquals(100, goal.limit());
    }

    @Test void unusedTrafficSurvivesExpirationAndUnlimitedStaysUnlimited() {
        assertEquals(130, calculate(user(1000, 100, 5), user(-500, 50, 20), NOW).limit());
        assertEquals(0, calculate(user(1000, 0, 5), user(2000, 20, 5), NOW).limit());
        assertEquals(0, calculate(user(1000, 20, 5), user(2000, 0, 5), NOW).limit());
    }
}
