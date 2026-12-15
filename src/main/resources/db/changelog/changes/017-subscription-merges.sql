--liquibase formatted sql

--changeset config-shop:017-subscription-merges
ALTER TABLE remnawave_subscriptions ADD COLUMN archived boolean NOT NULL DEFAULT false;

CREATE TABLE subscription_merges (
    source_id uuid PRIMARY KEY REFERENCES remnawave_subscriptions(id),
    target_id uuid REFERENCES remnawave_subscriptions(id),
    combine boolean NOT NULL,
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','PREPARED','APPLIED','COMPLETED','REVIEW')),
    previous_expiry timestamptz,
    target_expiry timestamptz,
    previous_limit bigint,
    target_limit bigint,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    CHECK (source_id <> target_id),
    CHECK (NOT combine OR target_id IS NOT NULL)
);
CREATE INDEX subscription_merges_due ON subscription_merges(next_attempt_at)
    WHERE status IN ('PENDING','PREPARED','APPLIED');
CREATE INDEX subscription_merges_target ON subscription_merges(target_id) WHERE status <> 'COMPLETED';

-- Previous merges lost the individual owners of top-ups. Grandfather paid accounts once.
WITH ranked AS (
    SELECT id, account_id, first_value(id) OVER (PARTITION BY account_id ORDER BY created_at, id) AS keeper
    FROM remnawave_subscriptions
)
INSERT INTO subscription_merges(source_id, target_id, combine)
SELECT id, keeper, EXISTS (SELECT 1 FROM top_ups t WHERE t.account_id = r.account_id AND top_up_source = 'EXTERNAL')
FROM ranked r WHERE id <> keeper;

UPDATE bot_users b SET preferred_subscription_id = m.target_id
FROM subscription_merges m WHERE b.preferred_subscription_id = m.source_id;

UPDATE remnawave_subscriptions SET archived = true WHERE id IN (SELECT source_id FROM subscription_merges);
CREATE UNIQUE INDEX one_subscription_per_account ON remnawave_subscriptions(account_id) WHERE NOT archived;
