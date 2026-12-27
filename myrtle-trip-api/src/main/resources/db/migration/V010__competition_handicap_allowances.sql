-- Preserve every already-created round and its existing scoring rules.
ALTER TABLE round ADD COLUMN competition_allowances_enabled boolean NOT NULL DEFAULT false;
ALTER TABLE scorecard ADD COLUMN handicap_basis numeric(18,8);

ALTER TABLE trip_tournament ADD COLUMN low_net_handicap_percent integer NOT NULL DEFAULT 100;
ALTER TABLE trip_tournament ADD CONSTRAINT ck_tournament_low_net_allowance
    CHECK (low_net_handicap_percent BETWEEN 0 AND 100);
