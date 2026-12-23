-- Separate published snapshot: draft event/round edits never change the participant view.
CREATE TABLE trip_participant_portal (
    trip_id bigint PRIMARY KEY REFERENCES trip(id) ON DELETE CASCADE,
    access_token varchar(43) UNIQUE,
    event_name varchar(150) NOT NULL,
    start_date date,
    end_date date,
    published_at timestamp with time zone NOT NULL
);

CREATE TABLE trip_participant_portal_round (
    trip_id bigint NOT NULL REFERENCES trip_participant_portal(trip_id) ON DELETE CASCADE,
    round_number integer NOT NULL,
    round_date date NOT NULL,
    course_name text NOT NULL,
    competition_label text NOT NULL,
    PRIMARY KEY (trip_id, round_number)
);
