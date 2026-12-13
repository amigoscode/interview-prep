-- The billing database. ./demo, ./check and the tests drop everything and run this file before every
-- scenario (see deploy/Db.java), so a change here takes effect on the next run.

create table customer (
    id    bigint primary key,
    name  text   not null,
    email text   not null
);

create table invoice (
    id               bigserial   primary key,
    customer_id      bigint      not null references customer (id),
    amount_pence     int         not null,
    due_date         date        not null,
    paid_at          timestamptz,
    -- Set when the payment reminder for this invoice has been sent. Null means "not reminded yet".
    reminder_sent_at timestamptz
);

-- Stands in for sending an email: one row is one reminder that went out to a customer.
-- sent_by is the instance that sent it.
create table email_outbox (
    id          bigserial   primary key,
    invoice_id  bigint      not null references invoice (id),
    customer_id bigint      not null references customer (id),
    sent_by     text        not null,
    created_at  timestamptz not null
);

-- Task 5. A work queue: one row per invoice that needs a reminder.
-- READY -> CLAIMED (by one instance, at claimed_at) -> DONE.
-- attempts goes up by one every time the row is claimed.
create table reminder_task (
    id         bigserial   primary key,
    invoice_id bigint      not null unique references invoice (id),
    state      text        not null default 'READY' check (state in ('READY', 'CLAIMED', 'DONE')),
    claimed_by text,
    claimed_at timestamptz,
    attempts   int         not null default 0
);

-- Task 2. The table ShedLock keeps its locks in: one row per lock name.
-- lock_until is when the lock expires; the instance that holds it is locked_by.
create table shedlock (
    name       varchar(64)  primary key,
    lock_until timestamptz  not null,
    locked_at  timestamptz  not null,
    locked_by  varchar(255) not null
);
