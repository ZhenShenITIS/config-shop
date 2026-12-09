package tg.configshop.dto;

import java.util.UUID;

public record TrafficPurchase(UUID id, int trafficGb, long price, Status status) {
    public enum Status {
        APPLYING, COMPLETED, MANUAL_REVIEW
    }
}
