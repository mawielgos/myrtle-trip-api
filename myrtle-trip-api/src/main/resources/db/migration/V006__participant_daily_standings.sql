-- Private, date-specific leaderboard snapshots from the same publication.
-- NULL distinguishes a pre-V006 publication; the organizer can republish it.
ALTER TABLE trip_participant_portal
    ADD COLUMN daily_standings text;
