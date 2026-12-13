-- Ships with v2. A constant default has been a catalogue-only change since Postgres 11: no table rewrite.
-- So this is instant. Is it?
alter table customer add column loyalty_points int not null default 0;
