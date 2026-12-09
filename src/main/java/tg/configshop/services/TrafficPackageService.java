package tg.configshop.services;

import tg.configshop.dto.TrafficPurchase;
import tg.configshop.exceptions.traffic.TrafficPackageNotFoundException;
import tg.configshop.model.TrafficPackage;

import java.util.List;
import java.util.UUID;

public interface TrafficPackageService {
    List<Integer> getAvailableTrafficPackageSizes();

    List<TrafficPackage> getAvailableTrafficPackages(UUID accountId);

    TrafficPackage getTrafficPackageByGb(UUID accountId, int trafficGb) throws TrafficPackageNotFoundException;

    TrafficPurchase buyTraffic(UUID accountId, UUID subscriptionId, UUID requestId, int trafficGb, long expectedPrice);
}
