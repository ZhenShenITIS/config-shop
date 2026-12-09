--liquibase formatted sql

--changeset config-shop:011-promo-access-days
ALTER TABLE promo_codes
    ALTER COLUMN amount DROP NOT NULL,
    ADD COLUMN access_days integer,
    ADD CONSTRAINT promo_codes_reward_ck CHECK (
        (amount IS NOT NULL AND access_days IS NULL)
        OR (amount IS NULL AND access_days IS NOT NULL AND access_days > 0 AND NOT is_referral AND referrer_id IS NULL)
    );

ALTER TABLE subscription_changes
    ADD COLUMN promo_code_id uuid REFERENCES promo_codes(id),
    DROP CONSTRAINT subscription_changes_devices_check,
    DROP CONSTRAINT subscription_changes_purchase_ck,
    ADD CONSTRAINT subscription_changes_devices_check CHECK (
        (promo_code_id IS NULL AND devices > 0)
        OR (promo_code_id IS NOT NULL AND devices = 0 AND days > 0 AND price = 0 AND expected_expiry IS NULL)
    ),
    ADD CONSTRAINT subscription_changes_purchase_ck CHECK (
        (promo_code_id IS NULL AND (
            (purchase_id IS NULL AND previous_expiry IS NULL AND previous_devices IS NULL AND target_expiry IS NULL
                AND target_devices IS NULL AND days > 0
                AND status IN ('PREPARING', 'TERMS_CHANGED', 'INSUFFICIENT_BALANCE', 'MANUAL_REVIEW'))
            OR (purchase_id IS NOT NULL AND previous_expiry IS NOT NULL AND previous_devices IS NOT NULL
                AND target_expiry IS NOT NULL AND target_devices IS NOT NULL AND target_devices > 0
                AND status IN ('APPLYING', 'APPLIED', 'COMPLETED', 'MANUAL_REVIEW'))
        ))
        OR (promo_code_id IS NOT NULL AND purchase_id IS NULL AND previous_devices IS NULL
            AND target_devices IS NULL AND (
                (previous_expiry IS NULL AND target_expiry IS NULL AND status IN ('PREPARING', 'MANUAL_REVIEW'))
                OR (previous_expiry IS NOT NULL AND target_expiry IS NOT NULL
                    AND status IN ('APPLYING', 'APPLIED', 'COMPLETED', 'MANUAL_REVIEW'))
            )
        )
    );
