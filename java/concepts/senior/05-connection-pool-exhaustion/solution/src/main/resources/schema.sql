create table if not exists product (
    id           bigint primary key,
    name         text   not null,
    price_cents  bigint not null check (price_cents > 0),
    weight_grams int    not null check (weight_grams > 0),
    stock        int    not null check (stock >= 0)
);

create table if not exists cart (
    id       bigint primary key,
    customer text   not null
);

create table if not exists cart_item (
    id         bigserial primary key,
    cart_id    bigint not null references cart (id),
    product_id bigint not null references product (id),
    quantity   int    not null check (quantity > 0)
);

-- One row per checkout. PAYMENT_PENDING: the stock is reserved and the payment provider has been
-- (or is about to be) asked for the money. PAID: the provider confirmed it. The idempotency key is
-- sent to the provider with every attempt, so asking again can never charge twice.
create table if not exists orders (
    id              bigserial   primary key,
    cart_id         bigint      not null references cart (id),
    total_cents     bigint      not null,
    status          text        not null check (status in ('PAYMENT_PENDING', 'PAID')),
    idempotency_key uuid        not null unique,
    payment_id      text,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now()
);

insert into product (id, name, price_cents, weight_grams, stock)
values (1, 'Mechanical keyboard', 8999, 900, 1000000),
       (2, 'USB-C cable', 999, 50, 1000000),
       (3, '27 inch monitor', 24999, 6500, 1000000),
       (4, 'Laptop stand', 3499, 1200, 1000000),
       (5, 'Webcam', 5999, 150, 1000000)
on conflict (id) do nothing;

-- 50 carts, each with three different products.
insert into cart (id, customer)
select n, 'customer-' || n
  from generate_series(1, 50) as n
on conflict (id) do nothing;

insert into cart_item (cart_id, product_id, quantity)
select c.id, ((c.id + k) % 5) + 1, k
  from cart c
 cross join generate_series(1, 3) as k
 where not exists (select 1 from cart_item);
