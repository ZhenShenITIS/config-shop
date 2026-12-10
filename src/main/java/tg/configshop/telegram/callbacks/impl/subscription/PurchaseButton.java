package tg.configshop.telegram.callbacks.impl.subscription;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.UUID;

final class PurchaseButton {
    private static final int QUOTED_RENEWAL_BYTES = 2 * 16 + Short.BYTES + Integer.BYTES + Long.BYTES;
    static final int QUOTED_RENEWAL_LENGTH = (QUOTED_RENEWAL_BYTES * 8 + 5) / 6;

    private PurchaseButton() {}

    static UUID decode(String value) {
        var bytes = Base64.getUrlDecoder().decode(value);
        if (bytes.length != 16) throw new IllegalArgumentException("Invalid purchase button ID");
        var buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    record QuotedRenewal(UUID operationId, UUID subscriptionId, int days, int devices, long price) {
        String encode() {
            // With the callback prefix, this fits in Telegram's 64-byte limit.
            var bytes = ByteBuffer.allocate(QUOTED_RENEWAL_BYTES)
                    .putLong(operationId.getMostSignificantBits()).putLong(operationId.getLeastSignificantBits())
                    .putLong(subscriptionId.getMostSignificantBits()).putLong(subscriptionId.getLeastSignificantBits())
                    // Preserve the wire format of confirmations already sent by the bot.
                    .putShort((short) days).putInt(devices).putLong(price);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.array());
        }

        static QuotedRenewal decode(String value) {
            var bytes = Base64.getUrlDecoder().decode(value);
            if (bytes.length != QUOTED_RENEWAL_BYTES) throw new IllegalArgumentException("Invalid renewal button");
            var buffer = ByteBuffer.wrap(bytes);
            var operationId = new UUID(buffer.getLong(), buffer.getLong());
            var subscriptionId = new UUID(buffer.getLong(), buffer.getLong());
            return new QuotedRenewal(operationId, subscriptionId, buffer.getShort(), buffer.getInt(), buffer.getLong());
        }
    }
}
