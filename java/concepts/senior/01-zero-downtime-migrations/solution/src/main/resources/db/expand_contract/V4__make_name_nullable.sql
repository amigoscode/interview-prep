-- Ships with v4, the first version that stops writing name. Without this, v4's inserts fail the NOT NULL.
-- v3, still running beside v4, keeps writing name: that is fine. Dropping NOT NULL does not scan the table.
alter table customer alter column name drop not null;
