alter table otps add column visitor_id uuid;

create index idx_otps_created_date on otps (created_date desc);
