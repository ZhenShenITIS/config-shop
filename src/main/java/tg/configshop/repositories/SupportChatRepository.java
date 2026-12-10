package tg.configshop.repositories;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tg.configshop.model.SupportMessage;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class SupportChatRepository {
    private final JdbcClient jdbc;

    public boolean hasWebUser(UUID accountId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM web_users WHERE account_id = :account AND email_verified_at IS NOT NULL)
                """).param("account", accountId).query(Boolean.class).single();
    }

    public boolean lockAccount(UUID accountId) {
        return jdbc.sql("SELECT id FROM accounts WHERE id = :account FOR UPDATE")
                .param("account", accountId).query(UUID.class).optional().isPresent();
    }

    public List<Conversation> conversations(String search, boolean awaitingReply, long offset, int limit) {
        return jdbc.sql("""
                SELECT u.account_id, u.email, last.operator_id IS NULL AS awaiting_reply,
                       left(last.body, 160) AS preview, last.photo_id IS NOT NULL AS has_photo, last.created_at
                FROM web_users u
                JOIN LATERAL (
                    SELECT operator_id, body, photo_id, created_at, id FROM support_messages
                    WHERE account_id = u.account_id ORDER BY created_at DESC, id DESC LIMIT 1
                ) last ON true
                WHERE u.email_verified_at IS NOT NULL
                  AND (strpos(lower(u.email), lower(:search)) > 0 OR starts_with(u.account_id::text, lower(:search)))
                  AND (NOT :awaiting OR last.operator_id IS NULL)
                ORDER BY last.created_at DESC, last.id DESC
                LIMIT :limit OFFSET :offset
                """).param("search", search).param("awaiting", awaitingReply)
                .param("offset", offset).param("limit", limit)
                .query((row, index) -> new Conversation(row.getObject("account_id", UUID.class), row.getString("email"),
                        row.getBoolean("awaiting_reply"), row.getString("preview"), row.getBoolean("has_photo"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant())).list();
    }

    public List<SupportMessage> messages(UUID accountId, UUID before, int limit) {
        var statement = jdbc.sql("""
                SELECT id, operator_id, body, photo_id, photo_type, created_at
                FROM support_messages WHERE account_id = :account
                """ + (before == null ? "" : """
                AND (created_at, id) < (SELECT created_at, id FROM support_messages
                                        WHERE id = :before AND account_id = :account)
                """) + " ORDER BY created_at DESC, id DESC LIMIT :limit")
                .param("account", accountId).param("limit", limit);
        if (before != null) statement.param("before", before);
        return statement.query((row, index) -> message(row)).list();
    }

    public Optional<SupportMessage> byRequest(UUID accountId, UUID requestId) {
        return jdbc.sql("""
                SELECT id, operator_id, body, photo_id, photo_type, created_at
                FROM support_messages WHERE account_id = :account AND request_id = :request
                """).param("account", accountId).param("request", requestId)
                .query((row, index) -> message(row)).optional();
    }

    public Optional<SupportMessage.Photo> photo(UUID accountId, UUID messageId) {
        return jdbc.sql("""
                SELECT photo_id, photo_type FROM support_messages
                WHERE account_id = :account AND id = :message AND photo_id IS NOT NULL
                """).param("account", accountId).param("message", messageId)
                .query((row, index) -> new SupportMessage.Photo(row.getObject("photo_id", UUID.class),
                        row.getString("photo_type"))).optional();
    }

    public SupportMessage add(UUID accountId, UUID operatorId, UUID requestId, String body, SupportMessage.Photo photo) {
        return jdbc.sql("""
                INSERT INTO support_messages (account_id, operator_id, request_id, body, photo_id, photo_type)
                VALUES (:account, :operator, :request, :body, :photo, :type)
                RETURNING id, operator_id, body, photo_id, photo_type, created_at
                """).param("account", accountId).param("operator", operatorId).param("request", requestId)
                .param("body", body).param("photo", photo == null ? null : photo.id())
                .param("type", photo == null ? null : photo.mediaType())
                .query((row, index) -> message(row)).single();
    }

    private static SupportMessage message(ResultSet row) throws SQLException {
        var photoId = row.getObject("photo_id", UUID.class);
        return new SupportMessage(row.getObject("id", UUID.class), row.getObject("operator_id", UUID.class),
                row.getString("body"), photoId == null ? null : new SupportMessage.Photo(photoId, row.getString("photo_type")),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    public record Conversation(UUID accountId, String email, boolean awaitingReply, String preview, boolean hasPhoto,
                               Instant updatedAt) { }
}
