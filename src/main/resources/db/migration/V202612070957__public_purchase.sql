-- Public visitor self-purchase: extra passport/locale/source columns on visitors, plus the
-- purchase application (one per visitor purchase) and its payment attempts (one per Cellulant checkout).
alter table visitors add column passport_expiry_date text;
alter table visitors add column passport_verified boolean not null default false;
alter table visitors add column passport_mrz text;
alter table visitors add column passport_bio_page_url varchar(512);
alter table visitors add column locale varchar(16);
alter table visitors add column source varchar(32) not null default 'ADMIN';

create table purchase_applications (
    id                uuid primary key,
    visitor_id        uuid          not null,
    reference         varchar(20)   not null,
    amount            numeric(12,2) not null,
    currency          varchar(3)    not null,
    status            varchar(20)   not null,
    expires_at        timestamptz   not null,
    paid_at           timestamptz,
    payment_reference varchar(100),
    deleted           boolean       not null default false,
    created_date      timestamptz,
    updated_date      timestamptz,
    deleted_date      timestamptz,
    created_by        uuid,
    updated_by        uuid
);

create unique index uq_purchase_applications_reference on purchase_applications (reference);
create index idx_purchase_applications_visitor on purchase_applications (visitor_id);
create index idx_purchase_applications_status_expiry on purchase_applications (status, expires_at);

create table purchase_payment_attempts (
    id                      uuid primary key,
    application_id          uuid         not null,
    merchant_transaction_id varchar(64)  not null,
    status                  varchar(20)  not null,
    checkout_url            text,
    provider_reference      varchar(100),
    raw_callback            text,
    deleted                 boolean      not null default false,
    created_date            timestamptz,
    updated_date            timestamptz,
    deleted_date            timestamptz,
    created_by              uuid,
    updated_by              uuid
);

create unique index uq_purchase_payment_attempts_merchant_tx on purchase_payment_attempts (merchant_transaction_id);
create index idx_purchase_payment_attempts_application on purchase_payment_attempts (application_id);
