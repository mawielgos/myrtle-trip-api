-- Record each explicitly confirmed attempt before contacting the mail server.
-- Do not retain recipient addresses, message contents, credentials or portal tokens.
CREATE TABLE trip_daily_update_delivery (
    id varchar(36) PRIMARY KEY,
    trip_id bigint NOT NULL REFERENCES trip(id) ON DELETE CASCADE,
    update_date date NOT NULL,
    fingerprint varchar(64) NOT NULL,
    mode varchar(12) NOT NULL,
    recipient_count integer NOT NULL CHECK (recipient_count > 0),
    created_at timestamp with time zone NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('PREVIEW', 'SENDING', 'SENT', 'CAPTURED', 'UNCERTAIN')),
    attempted_at timestamp with time zone
);
CREATE INDEX idx_daily_update_trip ON trip_daily_update_delivery(trip_id, attempted_at DESC);
