package tg.configshop.dto;

import com.google.common.hash.Hashing;
import lombok.Builder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

@Builder
public record RemnawaveUser(
        String uuid,
        Long id,
        String username,
        String shortUuid,
        double trafficLimitGigaBytes,
        int hwidDeviceLimit,
        UserTrafficInGigabytes userTraffic,
        Instant expireAt,
        String subscriptionUrl,
        long daysLeft,
        boolean isActive
) {
    // Bind confirmation to the displayed link without putting the secret URL in callback data.
    public String linkVersion() {
        return linkVersion(subscriptionUrl);
    }

    public static String linkVersion(String url) {
        if (url == null) return null;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                Hashing.sha256().hashString(url, StandardCharsets.UTF_8).asBytes());
    }
}
