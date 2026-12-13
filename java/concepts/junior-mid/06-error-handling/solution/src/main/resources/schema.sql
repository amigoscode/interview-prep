create table if not exists orders (
    id        bigserial primary key,
    reference text           not null unique,
    customer  text           not null,
    street    text           not null,
    city      text           not null,
    postcode  text           not null,
    total     numeric(10, 2) not null,
    status    text           not null
);

create table if not exists order_lines (
    order_id bigint not null references orders (id) on delete cascade,
    line_no  int    not null,
    product  text   not null,
    quantity int    not null,
    primary key (order_id, line_no)
);
