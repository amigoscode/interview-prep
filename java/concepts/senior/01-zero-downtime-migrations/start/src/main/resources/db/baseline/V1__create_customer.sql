-- Production today. Every plan starts from this table.
create table customer (
    id         bigserial   primary key,
    name       text        not null,
    email      text        not null,
    created_at timestamptz not null default now()
);
