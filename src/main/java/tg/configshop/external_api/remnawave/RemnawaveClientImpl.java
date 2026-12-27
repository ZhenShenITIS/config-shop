package tg.configshop.external_api.remnawave;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tg.configshop.external_api.remnawave.config.RemnawaveApiVersion;
import tg.configshop.external_api.remnawave.dto.squads.InternalSquad;
import tg.configshop.external_api.remnawave.dto.squads.InternalSquadsRootResponse;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveTrafficLimitAndInternalSquadsUpdateRequest;
import tg.configshop.external_api.remnawave.dto.user.RemnaveUserUpdateRequest;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveTrafficLimitUpdateRequest;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserRequest;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserRootResponse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
public class RemnawaveClientImpl implements RemnawaveClient {
    private final RestClient remnawaveRestClient;
    private final RemnawaveApiVersion apiVersion;

    private final long TRIAL_PERIOD_IN_SECONDS = 432000;

    @Value("${FREE_TRAFFIC_GB}")
    private long freeTrafficGb;

    @Override
    public RemnawaveUserResponse createBasicUser(String username, Long telegramId) {
        return createUser(username, telegramId, Instant.now().plusSeconds(TRIAL_PERIOD_IN_SECONDS));
    }

    @Override
    public RemnawaveUserResponse createExpiredUser(String username) {
        return createUser(username, null, Instant.EPOCH);
    }

    private RemnawaveUserResponse createUser(String username, Long telegramId, Instant expiresAt) {
        return remnawaveRestClient.post()
                .uri("/api/users")
                .body(new RemnawaveUserRequest(username, expiresAt, telegramId, freeTrafficGb * 1024L * 1024 * 1024,
                        0, getInternalSquads()))
                .retrieve()
                .body(RemnawaveUserRootResponse.class).response();
    }

    @Override
    public RemnawaveUserResponse getUser(RemnawaveUserRef user) {
        var result = remnawaveRestClient.get()
                .uri("/api/users/{identifier}", apiVersion.identifier(user))
                .retrieve().body(RemnawaveUserRootResponse.class);
        if (result == null) throw new IllegalStateException("Empty Remnawave user response");
        return result.response();
    }

    @Override
    public RemnawaveUserResponse getUserByUsername(String username) {
        return remnawaveRestClient.get()
                .uri("/api/users/by-username/{username}", username)
                .retrieve()
                .body(RemnawaveUserRootResponse.class)
                .response();
    }

    @Override
    public RemnawaveUserResponse updateSubscription(RemnawaveUserRef user, Instant expireAt, Integer hwidDeviceLimit) {
        RemnawaveUserRef selected = apiVersion.select(user);
        return remnawaveRestClient.patch()
                .uri("/api/users")
                .body(new RemnaveUserUpdateRequest(selected.uuid(), selected.id(), expireAt, hwidDeviceLimit))
                .retrieve()
                .body(RemnawaveUserRootResponse.class)
                .response();

    }

    @Override
    public RemnawaveUserResponse updateTrafficLimit(RemnawaveUserRef user, Long trafficLimitBytes) {
        RemnawaveUserRef selected = apiVersion.select(user);
        return remnawaveRestClient.patch()
                .uri("/api/users")
                .body(new RemnawaveTrafficLimitUpdateRequest(selected.uuid(), selected.id(), trafficLimitBytes))
                .retrieve()
                .body(RemnawaveUserRootResponse.class)
                .response();

    }

    @Override
    public RemnawaveUserResponse revokeSubscription(RemnawaveUserRef user) {
        var result = remnawaveRestClient.post()
                .uri("/api/users/{identifier}/actions/revoke", apiVersion.identifier(user))
                .body(java.util.Map.of("revokeOnlyPasswords", false))
                .retrieve().body(RemnawaveUserRootResponse.class);
        if (result == null) throw new IllegalStateException("Empty Remnawave revoke response");
        return result.response();
    }

    @Override
    public RemnawaveUserResponse resetUserTraffic(RemnawaveUserRef user) {
        return remnawaveRestClient.post()
                .uri("/api/users/{identifier}/actions/reset-traffic", apiVersion.identifier(user))
                .retrieve()
                .body(RemnawaveUserRootResponse.class)
                .response();
    }

    @Override
    public RemnawaveUserResponse updateTrafficLimitAndInternalSquads(RemnawaveUserRef user, Long trafficLimitBytes, List<String> activeInternalSquads) {
        RemnawaveUserRef selected = apiVersion.select(user);
        return remnawaveRestClient.patch()
                .uri("/api/users")
                .body(new RemnawaveTrafficLimitAndInternalSquadsUpdateRequest(selected.uuid(), selected.id(), trafficLimitBytes, activeInternalSquads))
                .retrieve()
                .body(RemnawaveUserRootResponse.class)
                .response();
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private record MergeUpdate(String uuid, Long id, Instant expireAt, long trafficLimitBytes,
                               List<String> activeInternalSquads) {}

    @Override
    public RemnawaveUserResponse updateMergedSubscription(RemnawaveUserRef user, Instant expiry, long limit, List<String> squads) {
        var selected = apiVersion.select(user);
        return remnawaveRestClient.patch().uri("/api/users")
                .body(new MergeUpdate(selected.uuid(), selected.id(), expiry, limit, squads))
                .retrieve().body(RemnawaveUserRootResponse.class).response();
    }

    @Override
    public void disableUser(RemnawaveUserRef user) {
        remnawaveRestClient.post().uri("/api/users/{identifier}/actions/disable", apiVersion.identifier(user))
                .retrieve().toBodilessEntity();
    }

    @Override
    public void updateDeviceCount(RemnawaveUserRef user, int countDevices) {
        RemnawaveUserRef selected = apiVersion.select(user);
        remnawaveRestClient.patch()
                .uri("/api/users")
                .body(new RemnaveUserUpdateRequest(selected.uuid(), selected.id(), null, countDevices))
                .retrieve()
                .toBodilessEntity();
    }

    private List<String> getInternalSquads() {
        List<InternalSquad> internalSquadList = remnawaveRestClient.get()
                .uri("/api/internal-squads")
                .retrieve()
                .body(InternalSquadsRootResponse.class)
                .response()
                .internalSquads();
        List<String> result = new ArrayList<>();
        for (InternalSquad is : internalSquadList) {
            if (!is.name().contains("serv")) {
                result.add(is.uuid());
            }
        }
        return result;
    }
}
