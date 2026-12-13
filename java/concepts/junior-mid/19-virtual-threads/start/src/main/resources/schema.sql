-- Runs on every start (spring.sql.init.mode=always).

create table if not exists route (
    code        varchar(7)  primary key,
    origin      varchar(60) not null,
    destination varchar(60) not null
);

insert into route (code, origin, destination) values
    ('LHR-JFK', 'London Heathrow', 'New York JFK'),
    ('LHR-CDG', 'London Heathrow', 'Paris Charles de Gaulle'),
    ('MAN-BCN', 'Manchester', 'Barcelona'),
    ('LGW-LIS', 'London Gatwick', 'Lisbon'),
    ('EDI-AMS', 'Edinburgh', 'Amsterdam')
on conflict (code) do nothing;

-- One row per search: what was found, and which thread served the request.
create table if not exists fare_search (
    id          bigserial    primary key,
    route       varchar(7)   not null references route (code),
    airline     varchar(60)  not null,
    price       numeric(12, 2) not null,
    currency    char(3)      not null,
    served_by   varchar(200) not null,
    virtual     boolean      not null,
    searched_at timestamptz  not null default now()
);
