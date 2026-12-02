create table if not exists product (
    id    bigint         primary key,
    name  text           not null,
    price numeric(10, 2) not null check (price > 0)
);

-- Every price change is written down, in the same transaction as the change itself.
create table if not exists price_change (
    id         bigserial      primary key,
    product_id bigint         not null references product (id),
    old_price  numeric(10, 2) not null,
    new_price  numeric(10, 2) not null,
    changed_at timestamptz    not null default now()
);

insert into product (id, name, price)
values (1, 'Mechanical keyboard', 89.00),
       (2, '4K monitor', 329.00),
       (3, 'USB-C dock', 149.00)
on conflict (id) do nothing;
