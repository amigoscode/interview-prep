-- Expand. Ships with v2.
-- Nullable and no default: a catalogue change only, no table rewrite. v1 never mentions the column, so it
-- keeps working, and rows v1 inserts during the deploy simply have full_name = null until the backfill.
alter table customer add column full_name text;
