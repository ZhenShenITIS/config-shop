--liquibase formatted sql

--changeset config-shop:012-traffic-purchases
ALTER TABLE purchases
    ADD COLUMN traffic_request_id uuid,
    ADD COLUMN traffic_status varchar(32),
    ADD CONSTRAINT purchases_traffic_status_ck CHECK (
        (traffic_request_id IS NULL AND traffic_status IS NULL)
        OR (type = 'TRAFFIC' AND traffic_request_id IS NOT NULL AND traffic_status IS NOT NULL
            AND traffic_status IN ('APPLYING', 'COMPLETED', 'MANUAL_REVIEW'))
    );

CREATE UNIQUE INDEX purchases_traffic_request_uq ON purchases (remnawave_subscription_id, traffic_request_id)
    WHERE traffic_request_id IS NOT NULL;
