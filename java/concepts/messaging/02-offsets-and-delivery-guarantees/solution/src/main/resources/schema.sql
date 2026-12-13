-- One row per customer wallet. Created by the first payment.
create table if not exists wallet (
    id              text   primary key,
    balance_cents   bigint not null default 0,
    -- The event id of the last payment credited. Setting it is idempotent: set it twice, same row.
    last_payment_id text
);

-- The customer's statement: one line for every credit. A payment credited twice shows up twice.
create table if not exists statement_line (
    id           bigserial   primary key,
    wallet_id    text        not null references wallet (id),
    event_id     text        not null,
    amount_cents bigint      not null,
    created_at   timestamptz not null default now()
);

-- Every payment event the wallet service has already applied, by the event id the payments service
-- gave it. Written in the same transaction as the credit, so either both are there or neither is.
create table if not exists processed_events (
    event_id     text        primary key,
    processed_at timestamptz not null default now()
);
