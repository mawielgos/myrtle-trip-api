-- Existing publications remain schedule-only until an organizer republishes.
ALTER TABLE trip_participant_portal
    ADD COLUMN published_content text NOT NULL DEFAULT '{"roundDetails":[],"standings":[]}';
