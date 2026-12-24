--liquibase formatted sql

--changeset config-shop:018-advertising-codes
ALTER TABLE promo_codes
    ADD COLUMN type varchar(16) NOT NULL DEFAULT 'REGULAR',
    ADD COLUMN description varchar(255);
UPDATE promo_codes SET type = 'REFERRAL' WHERE is_referral;

ALTER TABLE promo_codes
    DROP CONSTRAINT v2_promo_codes_referrer_ck,
    DROP CONSTRAINT promo_codes_reward_ck,
    DROP COLUMN is_referral;

ALTER TABLE promo_codes ADD CONSTRAINT promo_codes_reward_ck CHECK (
    (type = 'REGULAR' AND (
        (amount IS NOT NULL AND access_days IS NULL)
        OR (amount IS NULL AND access_days IS NOT NULL AND access_days > 0 AND referrer_id IS NULL)
    ))
    OR (amount IS NULL AND access_days IS NOT NULL AND access_days = 15 AND (
        (type = 'REFERRAL' AND referrer_id IS NOT NULL)
        OR (type = 'ADVERTISING' AND referrer_id IS NULL)
    ))
);
