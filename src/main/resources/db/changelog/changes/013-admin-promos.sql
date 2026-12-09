--liquibase formatted sql

--changeset config-shop:013-admin-promos
ALTER TABLE public.promo_codes
    ADD COLUMN enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN expires_at timestamptz;
