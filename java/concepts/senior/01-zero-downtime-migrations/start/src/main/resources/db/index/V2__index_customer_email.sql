-- Ships with v2: speeds up the new "find customer by email" feature.
create index customer_email_idx on customer (email);
