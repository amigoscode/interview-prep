-- The one-step change. Correct SQL, instant to run, and every request from v1 fails the moment it commits:
-- v1 is still running and still sends "name".
alter table customer rename column name to full_name;
