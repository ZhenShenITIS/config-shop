--liquibase formatted sql

--changeset config-shop:014-support-chat dbms:postgresql
CREATE TABLE public.support_messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id uuid NOT NULL REFERENCES public.accounts(id),
    operator_id uuid,
    request_id uuid NOT NULL,
    body varchar(4000),
    photo_id uuid,
    photo_type text,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (account_id, request_id),
    CHECK (body IS NOT NULL OR photo_id IS NOT NULL),
    CHECK ((photo_id IS NULL) = (photo_type IS NULL)),
    CHECK (photo_type IN ('image/jpeg', 'image/png'))
);
CREATE INDEX support_messages_history_idx ON public.support_messages (account_id, created_at DESC, id DESC);

--rollback DROP TABLE public.support_messages;
