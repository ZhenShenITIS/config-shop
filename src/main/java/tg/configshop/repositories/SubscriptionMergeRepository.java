package tg.configshop.repositories;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class SubscriptionMergeRepository {
    private final JdbcClient jdbc;

    public UUID current(UUID accountId) {
        return jdbc.sql("SELECT id FROM remnawave_subscriptions WHERE account_id = ? AND NOT archived")
                .param(accountId).query(UUID.class).optional().orElse(null);
    }

    public String statusForAccount(UUID accountId) {
        return jdbc.sql("""
                SELECT CASE WHEN bool_or(m.status = 'REVIEW') THEN 'REVIEW'
                            WHEN count(*) > 0 THEN 'PENDING' ELSE 'NONE' END
                FROM subscription_merges m JOIN remnawave_subscriptions s ON s.id = m.source_id
                WHERE s.account_id = ? AND m.status <> 'COMPLETED'
                """).param(accountId).query(String.class).single();
    }

    public boolean busy(UUID accountId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM subscription_changes c JOIN remnawave_subscriptions s ON s.id = c.subscription_id
                    WHERE s.account_id = :owner AND c.status IN ('PREPARING','APPLYING','APPLIED','MANUAL_REVIEW')
                    UNION ALL
                    SELECT 1 FROM purchases WHERE account_id = :owner AND traffic_status IN ('APPLYING','MANUAL_REVIEW')
                    UNION ALL
                    SELECT 1 FROM subscription_merges m JOIN remnawave_subscriptions s ON s.id = m.source_id
                    WHERE s.account_id = :owner AND m.status <> 'COMPLETED'
                )
                """).param("owner", accountId).query(Boolean.class).single();
    }

    public void archive(UUID source, UUID target, boolean combine) {
        jdbc.sql("UPDATE remnawave_subscriptions SET archived = true WHERE id = ?").param(source).update();
        jdbc.sql("INSERT INTO subscription_merges(source_id, target_id, combine) VALUES (?, ?, ?)")
                .params(source, target, combine).update();
    }

    public record Job(UUID sourceId, UUID targetId, boolean combine, String status,
                      Timestamp previousExpiry, Timestamp targetExpiry, Long previousLimit, Long targetLimit) {}

    // Process several legacy sources for the same target strictly in order, even after a timeout.
    public Optional<Job> claim() {
        return jdbc.sql("""
                UPDATE subscription_merges SET next_attempt_at = now() + interval '5 minutes'
                WHERE source_id = (
                    SELECT m.source_id FROM subscription_merges m
                    WHERE m.status IN ('PENDING','PREPARED','APPLIED') AND m.next_attempt_at <= now()
                      AND NOT EXISTS (
                        SELECT 1 FROM subscription_merges prior
                        WHERE prior.target_id = m.target_id AND prior.source_id < m.source_id AND prior.status <> 'COMPLETED')
                      AND NOT EXISTS (
                        SELECT 1 FROM subscription_changes c WHERE c.subscription_id IN (m.source_id, m.target_id)
                        AND c.status IN ('PREPARING','APPLYING','APPLIED','MANUAL_REVIEW'))
                      AND NOT EXISTS (
                        SELECT 1 FROM purchases p WHERE p.remnawave_subscription_id IN (m.source_id, m.target_id)
                        AND p.traffic_status IN ('APPLYING','MANUAL_REVIEW'))
                    ORDER BY m.next_attempt_at, m.source_id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                RETURNING source_id, target_id, combine, status, previous_expiry, target_expiry, previous_limit, target_limit
                """).query(Job.class).optional();
    }

    public void prepare(UUID source, Instant previous, Instant target, long previousLimit, long targetLimit) {
        jdbc.sql("""
                UPDATE subscription_merges SET previous_expiry = ?, target_expiry = ?, previous_limit = ?,
                    target_limit = ?, status = 'PREPARED' WHERE source_id = ?
                """).params(Timestamp.from(previous), Timestamp.from(target), previousLimit, targetLimit, source).update();
    }

    public void status(UUID source, String status) {
        jdbc.sql("UPDATE subscription_merges SET status = ? WHERE source_id = ?").params(status, source).update();
    }

    public String retry(UUID source) {
        return jdbc.sql("""
                UPDATE subscription_merges SET attempts = attempts + 1,
                    next_attempt_at = now() + interval '10 seconds' * least(30, power(2, attempts)),
                    status = CASE WHEN attempts >= 7 THEN 'REVIEW' ELSE status END
                WHERE source_id = ? RETURNING status
                """).param(source).query(String.class).single();
    }
}
