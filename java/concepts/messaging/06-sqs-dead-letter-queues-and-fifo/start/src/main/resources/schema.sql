-- Created again on every start, so every ./demo run and every test run begins empty.
drop table if exists event_attempt;
drop table if exists ledger_entry;
drop table if exists processed_event;
drop table if exists account;

-- One row per customer account. A deposit adds to the balance, a withdrawal takes from it.
create table account (
    id      text   primary key,
    balance bigint not null
);

-- One row per event that changed an account, or was declined, in the order the workers handled them.
-- A withdrawal with outcome DECLINED means the balance was too low at that moment.
create table ledger_entry (
    id            bigserial   primary key,
    event_id      text        not null,
    account_id    text        not null,
    type          text        not null,
    amount        bigint      not null,
    outcome       text        not null,
    balance_after bigint      not null,
    description   text        not null,
    applied_at    timestamptz not null default clock_timestamp()
);

-- One row every time a worker starts on a message, whatever happens next. outcome is empty while the
-- worker is busy. label is the event id, read from the body even when the body is not valid JSON.
-- SQS cannot tell you how often a message failed; this table can.
create table event_attempt (
    id            bigserial   primary key,
    message_id    text        not null,
    label         text        not null,
    account_id    text,
    event_type    text,
    worker        text        not null,
    receive_count int         not null,
    started_at    timestamptz not null default clock_timestamp(),
    finished_at   timestamptz,
    outcome       text,
    error         text
);

-- Events that have been handled, one row per event id. Used from Task 4.
create table processed_event (
    event_id     text        primary key,
    processed_at timestamptz not null default clock_timestamp()
);
