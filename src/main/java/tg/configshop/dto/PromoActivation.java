package tg.configshop.dto;

import java.util.UUID;

public sealed interface PromoActivation {
    record Balance(long amount) implements PromoActivation {}

    record AccessDays(UUID operationId, UUID subscriptionId, int days, Status status, boolean referral) implements PromoActivation {
        public enum Status { PENDING, APPLIED, MANUAL_REVIEW }
    }
}
