-- CONCURRENTLY: writers keep going while the index is built. It cannot run inside a transaction, and
-- Flyway sees that and runs this script outside one ([non-transactional] in the log). Keep it alone in its
-- own migration: Flyway refuses to mix it with transactional statements unless spring.flyway.mixed=true.
-- See also spring.flyway.postgresql.transactional-lock in application.properties.
create index concurrently customer_email_idx on customer (email);
