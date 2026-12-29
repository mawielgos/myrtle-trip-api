\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'myrtle_trip' OR current_user <> 'postgres'
        OR to_regclass('public.gem_group') IS NOT NULL
        OR to_regclass('public.trip') IS NULL
        OR (SELECT count(*) FROM public.gem_group_identity) <> 1
        OR NOT EXISTS (SELECT 1 FROM public.gem_group_identity
            WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid)
        OR (SELECT version FROM public.flyway_schema_history
            WHERE success ORDER BY installed_rank DESC LIMIT 1) IS DISTINCT FROM '011'
    THEN RAISE EXCEPTION 'Unexpected local DEV group schema/identity'; END IF;
    IF (SELECT array_agg(c.relname::text ORDER BY c.relname::text COLLATE "C") FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
           WHERE n.nspname='public' AND c.relkind='r' AND c.relname NOT IN ('gem_group_identity','flyway_schema_history'))
           IS DISTINCT FROM ARRAY['contest_result', 'course', 'course_hole', 'course_tee', 'course_tee_combo_hole', 'grouping', 'grouping_player', 'hole_score', 'player', 'player_winnings', 'prize_schedule', 'prize_schedule_payout', 'prize_winning', 'round', 'round_correction_log', 'round_event', 'round_hole_score', 'round_scramble_seed_round', 'round_team', 'round_team_exception', 'round_team_player', 'round_tee', 'round_tee_hole', 'score_history_entry', 'scorecard', 'team', 'team_hole_score', 'team_player', 'trip', 'trip_bill_inventory', 'trip_daily_update_delivery', 'trip_participant_portal', 'trip_participant_portal_round', 'trip_planned_round', 'trip_planned_round_event', 'trip_player', 'trip_player_payout_status', 'trip_tournament', 'trip_tournament_round']
    THEN RAISE EXCEPTION 'Unexpected business tables'; END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='gem_dev_myrtle_writer') THEN
        CREATE ROLE gem_dev_myrtle_writer LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
        COMMENT ON ROLE gem_dev_myrtle_writer IS 'GEM local secure DEV group writer';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles r WHERE rolname='gem_dev_myrtle_writer' AND rolcanlogin
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
        AND shobj_description(r.oid,'pg_authid')='GEM local secure DEV group writer'
        AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member=r.oid))
    THEN RAISE EXCEPTION 'Unexpected existing group writer role'; END IF;
END $$;
\password gem_dev_myrtle_writer
GRANT CONNECT ON DATABASE myrtle_trip TO gem_dev_myrtle_writer;
GRANT USAGE ON SCHEMA public TO gem_dev_myrtle_writer;
GRANT SELECT ON TABLE public.gem_group_identity, public.flyway_schema_history TO gem_dev_myrtle_writer;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
    public."contest_result",
    public."course",
    public."course_hole",
    public."course_tee",
    public."course_tee_combo_hole",
    public."grouping",
    public."grouping_player",
    public."hole_score",
    public."player",
    public."player_winnings",
    public."prize_schedule",
    public."prize_schedule_payout",
    public."prize_winning",
    public."round",
    public."round_correction_log",
    public."round_event",
    public."round_hole_score",
    public."round_scramble_seed_round",
    public."round_team",
    public."round_team_exception",
    public."round_team_player",
    public."round_tee",
    public."round_tee_hole",
    public."score_history_entry",
    public."scorecard",
    public."team",
    public."team_hole_score",
    public."team_player",
    public."trip",
    public."trip_bill_inventory",
    public."trip_daily_update_delivery",
    public."trip_participant_portal",
    public."trip_participant_portal_round",
    public."trip_planned_round",
    public."trip_planned_round_event",
    public."trip_player",
    public."trip_player_payout_status",
    public."trip_tournament",
    public."trip_tournament_round"
    TO gem_dev_myrtle_writer;
-- All V011 sequences are business sequences. Future schema versions require explicit review.
GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO gem_dev_myrtle_writer;
DO $$
BEGIN
    -- Guard object-specific privilege functions with CASE, not boolean
    -- predicate ordering: PostgreSQL may reorder WHERE conditions.
    IF has_schema_privilege('gem_dev_myrtle_writer','public','CREATE')
        OR has_database_privilege('gem_dev_myrtle_writer',current_database(),'CREATE')
        OR EXISTS (
          SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
          WHERE CASE WHEN n.nspname='public' AND t.relkind IN ('r','p','v','m','f')
            THEN (has_table_privilege('gem_dev_myrtle_writer',t.oid,'TRUNCATE,REFERENCES,TRIGGER')
                 OR t.relowner=(SELECT oid FROM pg_roles WHERE rolname='gem_dev_myrtle_writer')
                 OR (t.relname IN ('gem_group_identity','flyway_schema_history') AND
                   (has_table_privilege('gem_dev_myrtle_writer',t.oid,'INSERT,UPDATE,DELETE')
                    OR has_any_column_privilege('gem_dev_myrtle_writer',t.oid,'INSERT,UPDATE'))))
            ELSE false END)
        OR EXISTS (
          SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
          WHERE CASE WHEN n.nspname='public' AND t.relkind='S'
            THEN has_sequence_privilege('gem_dev_myrtle_writer',t.oid,'UPDATE')
            ELSE false END)
    THEN RAISE EXCEPTION 'Group writer has unexpected elevated privileges'; END IF;
END $$;
COMMIT;
\echo DEV WRITER READY: gem_dev_myrtle_writer. Registry and PROD unchanged.
