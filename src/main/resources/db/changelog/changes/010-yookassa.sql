--liquibase formatted sql

--changeset config-shop:010-yookassa
ALTER TABLE platega_payments
    ADD COLUMN provider varchar(16) NOT NULL DEFAULT 'PLATEGA',
    ADD COLUMN return_url text,
    ADD COLUMN first_request_at timestamptz,
    DROP CONSTRAINT v2_platega_payments_provider_uq,
    ADD CONSTRAINT payment_attempts_provider_id_uq UNIQUE (provider, provider_payment_id),
    ADD CONSTRAINT payment_attempts_provider_ck CHECK (
        provider = 'PLATEGA' OR (provider = 'YOOKASSA' AND request_id IS NOT NULL AND return_url IS NOT NULL)
    ),
    DROP CONSTRAINT v2_platega_payments_status_ck,
    ADD CONSTRAINT v2_platega_payments_status_ck CHECK (
        status IN ('CREATING', 'CREATION_UNCERTAIN', 'CREATION_FAILED', 'PENDING', 'CONFIRMED', 'CANCELED',
                   'DISPUTED', 'PARTIALLY_REFUNDED', 'CHARGEBACKED')
        OR (provider = 'YOOKASSA' AND status IN ('CREATION_EXPIRED', 'MANUAL_REVIEW', 'REFUNDED'))
    ),
    DROP CONSTRAINT platega_payments_attempt_ck,
    ADD CONSTRAINT platega_payments_attempt_ck CHECK (
        (provider_payment_id IS NULL AND request_id IS NOT NULL
            AND status IN ('CREATING', 'CREATION_UNCERTAIN', 'CREATION_FAILED', 'CREATION_EXPIRED'))
        OR (provider_payment_id IS NOT NULL
            AND status NOT IN ('CREATING', 'CREATION_UNCERTAIN', 'CREATION_FAILED', 'CREATION_EXPIRED'))
    );

CREATE INDEX yookassa_creation_pending_idx ON platega_payments (created_at, id)
    WHERE provider = 'YOOKASSA' AND status IN ('CREATING', 'CREATION_UNCERTAIN');

CREATE TABLE yookassa_refunds (
    provider_refund_id varchar(64) PRIMARY KEY,
    payment_attempt_id uuid NOT NULL REFERENCES platega_payments(id),
    amount numeric(20, 2) NOT NULL CHECK (amount > 0),
    currency varchar(3) NOT NULL CHECK (currency = 'RUB'),
    recorded_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX yookassa_refunds_payment_idx ON yookassa_refunds (payment_attempt_id);
