-- Asynchronous bulk visitor upload: one job row per upload plus one error row per failed input row.
create table visitor_bulk_jobs (
    id             uuid primary key,
    status         varchar(20) not null,
    total_rows     integer not null,
    processed_rows integer not null default 0,
    created_rows   integer not null default 0,
    failed_rows    integer not null default 0,
    started_at     timestamptz,
    finished_at    timestamptz,
    failure_reason varchar(1000),
    deleted        boolean not null default false,
    created_date   timestamptz,
    updated_date   timestamptz,
    deleted_date   timestamptz,
    created_by     uuid,
    updated_by     uuid
);

create table visitor_bulk_job_errors (
    id              uuid primary key,
    job_id          uuid not null references visitor_bulk_jobs (id),
    row_number      integer not null,
    passport_number varchar(100),
    message         varchar(1000) not null
);

create index idx_visitor_bulk_job_errors_job on visitor_bulk_job_errors (job_id, row_number);
