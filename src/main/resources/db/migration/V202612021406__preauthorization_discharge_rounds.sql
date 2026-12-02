-- Inpatient discharge: a round can be the provider's discharge request (final services + note).
alter table preauthorization_enhancements add column if not exists is_discharge boolean not null default false;
alter table preauthorization_enhancements add column if not exists note text;
