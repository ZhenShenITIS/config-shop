--liquibase formatted sql

--changeset config-shop:016-referrals
-- Fail on ambiguous legacy codes rather than redirecting an invitation to another owner.
CREATE UNIQUE INDEX promo_codes_upper_code_uq ON promo_codes (upper(code));

ALTER TABLE promo_codes DROP CONSTRAINT promo_codes_reward_ck;
UPDATE promo_codes SET amount = NULL, access_days = 15 WHERE is_referral;
ALTER TABLE promo_codes ADD CONSTRAINT promo_codes_reward_ck CHECK (
    (is_referral AND referrer_id IS NOT NULL AND amount IS NULL AND access_days IS NOT NULL AND access_days = 15)
    OR (NOT is_referral AND (
        (amount IS NOT NULL AND access_days IS NULL)
        OR (amount IS NULL AND access_days IS NOT NULL AND access_days > 0 AND referrer_id IS NULL)
    ))
);
ALTER TABLE email_confirmations DROP COLUMN referrer_account_id;
ALTER TABLE withdrawals ADD COLUMN request_id uuid;
CREATE UNIQUE INDEX withdrawals_request_uq ON withdrawals (account_id, request_id) WHERE request_id IS NOT NULL;
