-- The order service's tables.

create table if not exists stock (
    sku       text primary key,
    available int  not null check (available >= 0)
);

create table if not exists orders (
    id         text        primary key,
    sku        text        not null references stock (sku),
    quantity   int         not null check (quantity > 0),
    status     text        not null default 'PLACED',
    created_at timestamptz not null default now()
);

-- The outbox: every event the order service wants to publish, written in the same transaction as
-- the change it describes. The relay publishes the rows in id order and sets sent_at.
create table if not exists outbox (
    id           bigserial   primary key,
    event_id     uuid        not null unique,
    aggregate_id text        not null,
    type         text        not null,
    payload      text        not null,
    created_at   timestamptz not null default now(),
    sent_at      timestamptz,
    sent_by      text
);

-- The relay only ever looks for unsent rows. A partial index stays small however many sent rows pile up.
create index if not exists outbox_unsent on outbox (id) where sent_at is null;
create index if not exists outbox_unsent_by_aggregate on outbox (aggregate_id, id) where sent_at is null;

-- The billing service's tables. In production they would live in billing's own database.

create table if not exists invoice (
    id         bigserial   primary key,
    order_id   text        not null,
    status     text        not null default 'OPEN',
    created_at timestamptz not null default now()
);

create index if not exists invoice_order on invoice (order_id);

-- Every event billing has handled, by the event id the order service gave it.
create table if not exists processed_event (
    event_id   uuid        primary key,
    order_id   text        not null,
    type       text        not null,
    first_seen timestamptz not null default now(),
    duplicates int         not null default 0
);
