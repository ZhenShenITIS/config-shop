package tg.configshop.services.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.dto.RemnawaveLimitedWebhookEvent;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.RemnawaveUserRef;
import tg.configshop.external_api.remnawave.config.RemnawaveApiVersion;
import tg.configshop.external_api.remnawave.dto.squads.InternalSquad;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.external_api.remnawave.dto.user.UserTraffic;
import tg.configshop.model.RemnawaveSubscription;
import tg.configshop.repositories.RemnawaveSubscriptionRepository;
import tg.configshop.services.ExternalTrafficService;
import tg.configshop.services.TrafficLocks;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalTrafficServiceImpl implements ExternalTrafficService {
    private static final long BYTES_IN_GIGABYTE = 1024L * 1024 * 1024;

    private final RemnawaveSubscriptionRepository subscriptionRepository;
    private final RemnawaveClient remnawaveClient;
    private final RemnawaveApiVersion apiVersion;
    private final TrafficLocks trafficLocks;

    @Value("${remnawave.squads.whitelist-uuid}")
    private String whitelistSquadUuid;

    @Value("${remnawave.squads.traffic-limit-uuid}")
    private String trafficLimitSquadUuid;

    @Value("${remnawave.limit-grace-bytes:1000}")
    private long limitGraceBytes;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void handleLimitedWebhook(RemnawaveLimitedWebhookEvent event) {
        Long trafficLimitBytes = event.trafficLimitBytes();
        if (trafficLimitBytes == null || trafficLimitBytes == 0) {
            return;
        }
        if (event.usedTrafficBytes() == null || event.usedTrafficBytes() < trafficLimitBytes) {
            return;
        }

        RemnawaveSubscription subscription = getWebhookUser(event.user());
        RemnawaveUserRef remoteUser = subscription.remnawaveRef();
        synchronized (trafficLocks.forSubscription(subscription.getId())) {
            if (subscription.isArchived() || subscriptionRepository.webhookBlocked(subscription.getId())) return;
            var current = remnawaveClient.getUser(remoteUser);
            long usedTrafficBytes = getUsedTrafficBytes(current);
            // A purchase may have reset usage or advanced the limit since Remnawave sent the event.
            if (!trafficLimitBytes.equals(current.trafficLimitBytes()) || usedTrafficBytes < trafficLimitBytes) {
                log.info("Skip stale Remnawave limited webhook for subscription {}", subscription.getId());
                return;
            }

            var activeInternalSquads = replaceSquad(getActiveInternalSquadUuids(current),
                    whitelistSquadUuid, trafficLimitSquadUuid);
            long newTrafficLimitBytes = usedTrafficBytes + limitGraceBytes;
            remnawaveClient.updateTrafficLimitAndInternalSquads(remoteUser, newTrafficLimitBytes, activeInternalSquads);
            log.info("Handled Remnawave limited webhook for local user {} / remote user {}: limit {} -> {}, squads {}",
                    subscription.getId(), remoteUser, trafficLimitBytes, newTrafficLimitBytes, activeInternalSquads);
        }
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void applyTrafficPurchase(RemnawaveUserRef user, int trafficGb) {
        RemnawaveSubscription subscription = getSubscription(user);
        synchronized (trafficLocks.forSubscription(subscription.getId())) {
            addTraffic(subscription, trafficGb);
        }
    }

    private void addTraffic(RemnawaveSubscription subscription, int trafficGb) {
        RemnawaveUserRef remoteUser = subscription.remnawaveRef();
        RemnawaveUserResponse remnawaveUser = remnawaveClient.getUser(remoteUser);

        long currentLimit = remnawaveUser.trafficLimitBytes() == null ? 0L : remnawaveUser.trafficLimitBytes();
        long usedTrafficBytes = getUsedTrafficBytes(remnawaveUser);
        long purchasedBytes = (long) trafficGb * BYTES_IN_GIGABYTE;
        long remainder = currentLimit - usedTrafficBytes;
        long newTrafficLimitBytes = remainder + purchasedBytes;

        if (newTrafficLimitBytes <= 0) {
            log.error("Calculated invalid Remnawave traffic limit for local user {} / remote user {}: currentLimit={}, used={}, trafficGb={}, newLimit={}",
                    subscription.getId(), remoteUser, currentLimit, usedTrafficBytes, trafficGb, newTrafficLimitBytes);
            throw new IllegalStateException("Calculated Remnawave traffic limit must be positive");
        }

        List<String> activeInternalSquads = squadsAfterCredit(remnawaveUser);

        remnawaveClient.resetUserTraffic(remoteUser);
        remnawaveClient.updateTrafficLimitAndInternalSquads(remoteUser, newTrafficLimitBytes, activeInternalSquads);

        log.info("Applied Remnawave traffic purchase for local user {} / remote user {}: currentLimit={}, used={}, purchasedGb={}, newLimit={}, squads={}",
                subscription.getId(), remoteUser, currentLimit, usedTrafficBytes, trafficGb, newTrafficLimitBytes, activeInternalSquads);
    }

    @Override
    public List<String> squadsAfterCredit(RemnawaveUserResponse user) {
        return replaceSquad(getActiveInternalSquadUuids(user), trafficLimitSquadUuid, whitelistSquadUuid);
    }

    private RemnawaveSubscription getSubscription(RemnawaveUserRef user) {
        RemnawaveUserRef selected = apiVersion.select(user);
        RemnawaveSubscription subscription = (apiVersion.isV2()
                ? subscriptionRepository.findByRemnawaveUuid(selected.uuid())
                : subscriptionRepository.findByRemnawaveId(selected.id()))
                .orElseThrow(() -> new IllegalStateException("User not found by Remnawave reference: " + user));
        validateUserReference(user, subscription);
        return subscription;
    }

    private RemnawaveSubscription getWebhookUser(RemnawaveUserRef user) {
        Optional<RemnawaveSubscription> found = user.id() == null
                ? Optional.empty()
                : subscriptionRepository.findByRemnawaveId(user.id());
        if (found.isEmpty() && user.uuid() != null && !user.uuid().isBlank()) {
            found = subscriptionRepository.findByRemnawaveUuid(user.uuid());
        }
        RemnawaveSubscription subscription = found.orElseThrow(
                () -> new IllegalStateException("Webhook user not found: " + user));
        validateUserReference(user, subscription);
        return subscription;
    }

    private void validateUserReference(RemnawaveUserRef user, RemnawaveSubscription subscription) {
        boolean conflictingId = user.id() != null && subscription.getRemnawaveId() != null
                && !Objects.equals(user.id(), subscription.getRemnawaveId());
        boolean conflictingUuid = user.uuid() != null && !user.uuid().isBlank()
                && !Objects.equals(user.uuid(), subscription.getRemnawaveUuid());
        if (conflictingId || conflictingUuid) {
            throw new IllegalStateException("Conflicting Remnawave identifiers for local user " + subscription.getId());
        }
    }

    private long getUsedTrafficBytes(RemnawaveUserResponse remnawaveUser) {
        UserTraffic userTraffic = remnawaveUser.userTraffic();
        return userTraffic == null || userTraffic.usedTrafficBytes() == null ? 0L : userTraffic.usedTrafficBytes();
    }

    private List<String> getActiveInternalSquadUuids(RemnawaveUserResponse remnawaveUser) {
        if (remnawaveUser.activeInternalSquads() == null) {
            return List.of();
        }

        return remnawaveUser.activeInternalSquads().stream()
                .map(InternalSquad::uuid)
                .filter(uuid -> uuid != null && !uuid.isBlank())
                .toList();
    }

    private List<String> replaceSquad(List<String> currentSquads, String squadToRemove, String squadToAdd) {
        Set<String> updatedSquads = new LinkedHashSet<>(currentSquads);
        updatedSquads.remove(squadToRemove);
        updatedSquads.add(squadToAdd);
        return List.copyOf(updatedSquads);
    }
}
