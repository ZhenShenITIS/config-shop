package tg.configshop.external_api.remnawave;

import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;

import java.time.Instant;
import java.util.List;

public interface RemnawaveClient {
    default RemnawaveUserResponse createBasicUser(String username) { return createBasicUser(username, null); }
    RemnawaveUserResponse createBasicUser (String username, Long telegramId);
    RemnawaveUserResponse createExpiredUser(String username);
    RemnawaveUserResponse getUser (RemnawaveUserRef user);
    RemnawaveUserResponse getUserByUsername (String username);
    RemnawaveUserResponse updateSubscription (RemnawaveUserRef user, Instant expireAt, Integer hwidDeviceLimit);
    RemnawaveUserResponse updateTrafficLimit (RemnawaveUserRef user, Long trafficLimitBytes);
    RemnawaveUserResponse revokeSubscription(RemnawaveUserRef user);
    RemnawaveUserResponse resetUserTraffic (RemnawaveUserRef user);
    RemnawaveUserResponse updateTrafficLimitAndInternalSquads (RemnawaveUserRef user, Long trafficLimitBytes, List<String> activeInternalSquads);
    RemnawaveUserResponse updateMergedSubscription(RemnawaveUserRef user, Instant expiry, long limit, List<String> squads);
    void disableUser(RemnawaveUserRef user);
    void updateDeviceCount (RemnawaveUserRef user, int countOfDevices);


}
