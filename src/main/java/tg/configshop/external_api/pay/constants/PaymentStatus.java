package tg.configshop.external_api.pay.constants;

public enum PaymentStatus {
    PENDING, CANCELED, CONFIRMED, CHARGEBACKED, PARTIALLY_REFUNDED, DISPUTED,
    CREATING, CREATION_UNCERTAIN, CREATION_FAILED, CREATION_EXPIRED, MANUAL_REVIEW, REFUNDED;

    public boolean requiresReview() {
        return this == CHARGEBACKED || this == PARTIALLY_REFUNDED || this == DISPUTED
                || this == MANUAL_REVIEW || this == REFUNDED;
    }
}
