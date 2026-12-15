-- Writes sent by the Minet provider portal with an `actor` (the real facility user behind the shared service account).
create table actor_audit (
    id                     uuid primary key,
    method                 varchar(10)  not null,
    path                   varchar(500) not null,
    path_pattern           varchar(500),
    status                 integer      not null,
    actor_username         varchar(255),
    actor_provider_user_id varchar(255),
    actor_inbound_user_id  varchar(255),
    token_user             varchar(255),
    created_at             timestamptz  not null
);

create index idx_actor_audit_created_at on actor_audit (created_at);
create index idx_actor_audit_username on actor_audit (actor_username);
