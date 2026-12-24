-- Preserve the calculation policy of initialized and historical events.
ALTER TABLE trip ADD COLUMN db_history_window_size integer,
                 ADD COLUMN db_history_counting_scores integer;

UPDATE trip
SET db_history_window_size = 6, db_history_counting_scores = 3
WHERE COALESCE(initialized, false) = false AND status = 'PLANNING';

ALTER TABLE trip ALTER COLUMN db_history_window_size SET DEFAULT 6,
                 ALTER COLUMN db_history_counting_scores SET DEFAULT 3,
                 ADD CONSTRAINT trip_db_history_policy_check CHECK (
                     (db_history_window_size IS NULL AND db_history_counting_scores IS NULL)
                     OR (db_history_window_size IS NOT NULL AND db_history_counting_scores IS NOT NULL
                         AND db_history_window_size BETWEEN 1 AND 100
                         AND db_history_counting_scores BETWEEN 1 AND db_history_window_size)
                 );
