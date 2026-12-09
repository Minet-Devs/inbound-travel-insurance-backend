-- Claims and pre-authorizations created in Minet (for Minet members on INBOUND schemes) are imported here.
-- source: where the record was created (INBOUND = in this system, MINET = imported from Minet).
-- minet_*_type: how Minet captured it (DC = direct claim at the facility, PROXY = keyed in by Minet staff).
-- minet_*_id is Minet's own id; it makes re-sends from Minet idempotent.

alter table claims add column source              varchar(10) not null default 'INBOUND';
alter table claims add column minet_claim_id      varchar(64);
alter table claims add column minet_claim_number  varchar(100);
alter table claims add column minet_claim_type    varchar(10);
alter table claims add column minet_status        varchar(64);

create unique index ux_claims_minet_claim_id on claims (minet_claim_id)
    where minet_claim_id is not null and deleted = false;

alter table preauthorizations add column source                varchar(10) not null default 'INBOUND';
alter table preauthorizations add column minet_preauth_id      varchar(64);
alter table preauthorizations add column minet_preauth_number  varchar(100);
alter table preauthorizations add column minet_preauth_type    varchar(10);
alter table preauthorizations add column minet_status          varchar(64);
alter table preauthorizations add column minet_last_event_id   varchar(100);
alter table preauthorizations add column status_changed_at     timestamp with time zone;
alter table preauthorizations add column status_comments       text;

create unique index ux_preauthorizations_minet_preauth_id on preauthorizations (minet_preauth_id)
    where minet_preauth_id is not null and deleted = false;
