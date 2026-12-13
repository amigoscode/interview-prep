-- Applied on every start (./demo, ./check, ./mvnw verify): the table is dropped and created again,
-- so the database always has exactly what this file says. In a real project this would be a
-- Flyway or Liquibase migration.
drop table if exists payment;

create table payment (
    id          bigserial        primary key,
    amount      numeric(19,2)    not null check (amount > 0),
    refunded    numeric(19,2)    not null default 0 check (refunded >= 0 and refunded <= amount),
    status      text             not null,
    captured_on date             not null
);
