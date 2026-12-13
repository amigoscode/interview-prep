-- A constant default has been a catalogue-only change since Postgres 11: no table rewrite.
-- It still needs an ACCESS EXCLUSIVE lock, for a moment. If it cannot get the lock it waits, and every
-- query that arrives after it waits behind it. lock_timeout makes it give up instead (SQLSTATE 55P03),
-- and LockTimeoutRetry tries again. SET LOCAL lasts until the end of this migration's transaction, so it
-- does not stay on the pooled connection afterwards.
set local lock_timeout = '2s';

alter table customer add column loyalty_points int not null default 0;
