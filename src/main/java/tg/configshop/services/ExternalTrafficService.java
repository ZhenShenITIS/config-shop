package tg.configshop.services;

import tg.configshop.external_api.remnawave.RemnawaveUserRef;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.dto.RemnawaveLimitedWebhookEvent;

import java.util.List;

public interface ExternalTrafficService {
    void handleLimitedWebhook(RemnawaveLimitedWebhookEvent event);

    List<String> squadsAfterCredit(RemnawaveUserResponse user);

    void applyTrafficPurchase(RemnawaveUserRef user, int trafficGb);
}
