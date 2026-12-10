-- Pre-authorizations raised here are copied into Minet (view-only there unless Minet is allowed to act on them).
-- One row per pre-authorization: change_version goes up on every change made here; the sender job sends the
-- current state while change_version > sent_version. Minet's own status updates do not raise change_version.

create table minet_preauth_sync (
    preauth_id      uuid primary key,
    change_version  bigint                   not null default 1,
    sent_version    bigint                   not null default 0,
    attempts        integer                  not null default 0,
    next_attempt_at timestamp with time zone not null,
    last_error      text,
    last_sent_at    timestamp with time zone,
    created_at      timestamp with time zone not null,
    updated_at      timestamp with time zone not null
);

create index ix_minet_preauth_sync_due on minet_preauth_sync (next_attempt_at)
    where change_version > sent_version;
