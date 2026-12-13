-- Created again on every start, so every ./demo run and every test run begins empty.
drop table if exists job_run;
drop table if exists processed_job;

-- One row every time a worker starts a job. outcome is empty while the job is running.
-- A row with outcome SENT is an e-mail that reached a customer: two SENT rows for one job_id means
-- that customer got the same invoice twice.
create table job_run (
    id            bigserial primary key,
    job_id        text        not null,
    worker        text        not null,
    receive_count int         not null,
    started_at    timestamptz not null default clock_timestamp(),
    finished_at   timestamptz,
    outcome       text
);

-- Jobs that have been done, one row per job. Used from Task 6.
create table processed_job (
    job_id       text        primary key,
    worker       text        not null,
    processed_at timestamptz not null default clock_timestamp()
);
