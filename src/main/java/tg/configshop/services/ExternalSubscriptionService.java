package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.dto.UserTrafficInGigabytes;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.model.RemnawaveSubscription;
import tg.configshop.util.DateUtil;

import java.util.Objects;
import java.util.UUID;

@Service @RequiredArgsConstructor
public class ExternalSubscriptionService {
    private final RemnawaveClient remnawaveClient;
    private final SubscriptionAccessService subscriptions;
    private final SubscriptionChangeService changes;

    public RemnawaveUser getExternalUser(UUID accountId, UUID subscriptionId) {
        return toUser(loadUser(subscriptions.requireOwned(accountId, subscriptionId)), null);
    }

    public boolean hasActiveSubscription(UUID accountId) {
        return subscriptions.unarchived(accountId).stream()
                .anyMatch(subscription -> !DateUtil.isExpired(loadUser(subscription).expireAt()));
    }

    private RemnawaveUserResponse loadUser(RemnawaveSubscription subscription) {
        var subscriptionId = subscription.getId();
        RemnawaveUserResponse response;
        try {
            response = remnawaveClient.getUser(subscription.remnawaveRef());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid Remnawave reference for subscription " + subscriptionId, e);
        }
        if (response == null || response.expireAt() == null)
            throw new IllegalStateException("Missing Remnawave subscription data for " + subscriptionId);
        if (subscription.getRemnawaveId() != null && !Objects.equals(subscription.getRemnawaveId(), response.id()))
            throw new IllegalStateException("Conflicting Remnawave ID for subscription " + subscriptionId);
        return response;
    }

    public RemnawaveUser getExternalUserWithConnection(UUID accountId, UUID subscriptionId) {
        try {
            var response = changes.connectionDetails(accountId, subscriptionId);
            return toUser(response, response.safeSubscriptionUrl());
        } catch (SubscriptionAccessException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid Remnawave reference for subscription " + subscriptionId, e);
        }
    }

    public RemnawaveUser reissueLink(UUID accountId, UUID subscriptionId, String expectedVersion) {
        var response = changes.reissueLink(accountId, subscriptionId, expectedVersion);
        return toUser(response, response.safeSubscriptionUrl());
    }

    private static RemnawaveUser toUser(RemnawaveUserResponse response, String url) {
        return RemnawaveUser.builder().expireAt(response.expireAt()).subscriptionUrl(url)
                .daysLeft(DateUtil.getDaysLeft(response.expireAt()))
                .hwidDeviceLimit(response.hwidDeviceLimit() == null ? 0 : response.hwidDeviceLimit())
                .userTraffic(response.userTraffic() == null ? new UserTrafficInGigabytes(0, 0) : new UserTrafficInGigabytes(response.userTraffic()))
                .uuid(response.uuid()).id(response.id()).shortUuid(response.shortUuid()).username(response.username())
                .trafficLimitGigaBytes(response.trafficLimitBytes() == null ? 0 : response.trafficLimitBytes() / (1024.0 * 1024 * 1024))
                .isActive(!DateUtil.isExpired(response.expireAt())).build();
    }
}
