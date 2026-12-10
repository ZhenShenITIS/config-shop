package tg.configshop.model;

import java.time.Instant;
import java.util.UUID;

public record SupportMessage(UUID id, UUID operatorId, String body, Photo photo, Instant createdAt) {
    public record Photo(UUID id, String mediaType) { }
}
