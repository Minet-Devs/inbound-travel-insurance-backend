alter table visitors add column fetched_by_insurer boolean not null default false;

-- Make the backfill explicit: every record that existed before this column is marked as not yet fetched.
update visitors set fetched_by_insurer = false;
