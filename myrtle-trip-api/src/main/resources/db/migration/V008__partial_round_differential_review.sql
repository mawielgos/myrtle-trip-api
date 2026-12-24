-- Nullable review fingerprint; no existing history, results or payouts are modified.
ALTER TABLE score_history_entry ADD COLUMN partial_round_signature varchar(512);
