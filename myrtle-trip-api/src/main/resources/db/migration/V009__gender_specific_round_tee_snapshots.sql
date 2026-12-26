-- Additive only: existing round tee values do not establish historical gender provenance.
ALTER TABLE round_tee
    ADD COLUMN snapshot_gender varchar(1),
    ADD COLUMN women_course_rating numeric(5,2),
    ADD COLUMN women_slope integer,
    ADD COLUMN women_par_total integer,
    ADD CONSTRAINT ck_round_tee_snapshot_gender CHECK (snapshot_gender IN ('M', 'F'));

ALTER TABLE round_tee_hole
    ADD COLUMN women_par integer,
    ADD COLUMN women_handicap integer;
