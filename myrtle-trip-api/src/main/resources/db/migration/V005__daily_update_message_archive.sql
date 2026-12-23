-- Preserve the exact confirmed version of each message, including attempts
-- whose SMTP outcome cannot be established. Older V004 records remain intact.
ALTER TABLE trip_daily_update_delivery
    ADD COLUMN archive_subject text,
    ADD COLUMN archive_sender text,
    ADD COLUMN archive_addresses text,
    ADD COLUMN archive_html text,
    ADD COLUMN archive_text text,
    ADD COLUMN archive_published_at timestamp with time zone,
    ADD COLUMN capture_file text;
