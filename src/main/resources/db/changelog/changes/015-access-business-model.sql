--liquibase formatted sql

--changeset config-shop:015-access-business-model
ALTER TABLE purchases
    DROP CONSTRAINT v2_purchases_parameters_ck,
    ADD CONSTRAINT v2_purchases_parameters_ck CHECK (
        (type = 'SUBSCRIPTION' AND sub_days IS NOT NULL AND sub_days > 0
            AND (sub_devices IS NULL OR sub_devices > 0) AND traffic_gb IS NULL AND device_count IS NULL)
        OR (type = 'TRAFFIC' AND traffic_gb IS NOT NULL AND traffic_gb > 0
            AND sub_days IS NULL AND sub_devices IS NULL AND device_count IS NULL)
        OR (type = 'DEVICE' AND device_count IS NOT NULL AND device_count > 0
            AND sub_days IS NULL AND sub_devices IS NULL AND traffic_gb IS NULL)
    );

ALTER TABLE subscription_changes
    ADD COLUMN initial_purchase boolean NOT NULL DEFAULT false,
    DROP CONSTRAINT subscription_changes_devices_check,
    DROP CONSTRAINT subscription_changes_purchase_ck,
    ADD CONSTRAINT subscription_changes_devices_check CHECK (
        (promo_code_id IS NULL AND (devices > 0 OR (devices = 0 AND days > 0)))
        OR (promo_code_id IS NOT NULL AND devices = 0 AND days > 0 AND price = 0 AND expected_expiry IS NULL)
    ),
    ADD CONSTRAINT subscription_changes_initial_purchase_ck CHECK (
        NOT initial_purchase OR (promo_code_id IS NULL AND devices = 0 AND days > 0 AND expected_expiry IS NULL)
    ),
    ADD CONSTRAINT subscription_changes_purchase_ck CHECK (
        (promo_code_id IS NULL AND (
            (purchase_id IS NULL AND previous_expiry IS NULL AND previous_devices IS NULL AND target_expiry IS NULL
                AND target_devices IS NULL AND days > 0
                AND status IN ('PREPARING', 'TERMS_CHANGED', 'INSUFFICIENT_BALANCE', 'MANUAL_REVIEW'))
            OR (purchase_id IS NOT NULL AND previous_expiry IS NOT NULL AND target_expiry IS NOT NULL
                AND target_devices IS NOT NULL
                AND ((devices = 0 AND target_devices = 0)
                    OR (devices > 0 AND previous_devices IS NOT NULL AND target_devices > 0))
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
