-- Applied on every start. The invoices themselves are reset by reset.sql (./demo and the tests).

create table if not exists app_user (
    username      text primary key,
    password_hash text not null,
    merchant_id   text not null,
    roles         text not null -- comma separated, for example USER,ADMIN
);

create table if not exists invoice (
    id           bigserial primary key,
    merchant_id  text   not null,
    number       text   not null,
    customer     text   not null,
    amount_cents bigint not null check (amount_cents > 0),
    status       text   not null,
    updated_by   text   not null
);

create index if not exists invoice_merchant_id on invoice (merchant_id);

-- Three demo users. The password of all three is "password", stored as a bcrypt hash.
insert into app_user (username, password_hash, merchant_id, roles)
values ('alice', '{bcrypt}$2a$10$s7qs9DawgqfWIUDQ99m6iOzLZ5pyxOLgYOf9SUx0JMCktcLeXMkaa', 'merchant-a', 'USER'),
       ('bob',   '{bcrypt}$2a$10$s7qs9DawgqfWIUDQ99m6iOzLZ5pyxOLgYOf9SUx0JMCktcLeXMkaa', 'merchant-b', 'USER'),
       ('admin', '{bcrypt}$2a$10$s7qs9DawgqfWIUDQ99m6iOzLZ5pyxOLgYOf9SUx0JMCktcLeXMkaa', 'platform',   'USER,ADMIN')
on conflict (username) do update
    set password_hash = excluded.password_hash,
        merchant_id   = excluded.merchant_id,
        roles         = excluded.roles;
