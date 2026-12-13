-- Contract. Ships with v5, a later release. Safe only because no version that can still be running (v4
-- and v5) reads or writes name, and rolling back from v5 to v4 does not need it either.
alter table customer drop column name;
