package tg.configshop.external_api.remnawave.dto.user;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Builder;
import tg.configshop.external_api.remnawave.dto.squads.InternalSquad;

import java.net.URI;
import java.time.Instant;
import java.util.List;

@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public record RemnawaveUserResponse(
        String uuid,
        Long id,
        String username,
        String status,
        Long telegramId,
        String shortUuid,
        Long trafficLimitBytes,
        Integer hwidDeviceLimit,
        UserTraffic userTraffic,
        Instant expireAt,
        String subscriptionUrl,
        List<InternalSquad> activeInternalSquads
) {
    public String safeSubscriptionUrl() {
        if (subscriptionUrl == null) return null;
        try {
            var uri = URI.create(subscriptionUrl);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    ? subscriptionUrl : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
