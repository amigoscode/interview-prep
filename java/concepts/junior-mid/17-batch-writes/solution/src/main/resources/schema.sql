-- Runs on every start, so every run begins with empty tables.

-- Counts every statement Postgres executes. ./demo and ./inspect read it. It needs
-- shared_preload_libraries=pg_stat_statements, which compose.yaml sets.
create extension if not exists pg_stat_statements;

drop table if exists stock_level, product, price_change;
drop sequence if exists product_seq, stock_level_seq;

-- Ids come from sequences that move 50 at a time. Hibernate asks once and uses the 50 values in
-- memory, so allocationSize = 50 in Product and StockLevel must match INCREMENT BY 50 here.
create sequence product_seq increment by 50;
create sequence stock_level_seq increment by 50;

create table product (
    id    bigint        primary key default nextval('product_seq'),
    sku   text          not null unique,
    name  text          not null,
    price numeric(10,2) not null check (price >= 0)
);

create table stock_level (
    id         bigint primary key default nextval('stock_level_seq'),
    product_id bigint not null references product (id),
    warehouse  text   not null,
    quantity   int    not null check (quantity >= 0)
);

create index stock_level_product_id on stock_level (product_id);

-- The id is a UUID made in Java (see PriceChange).
create table price_change (
    id         uuid          primary key,
    sku        text          not null,
    price      numeric(10,2) not null,
    changed_at timestamptz   not null
);
