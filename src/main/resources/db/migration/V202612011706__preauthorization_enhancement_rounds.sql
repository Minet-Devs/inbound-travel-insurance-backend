-- Pre-authorizations can now go through several enhancement rounds: an INCOMPLETE pre-auth is topped up
-- with more services by its provider and sent back for approval. Each round is one
-- preauthorization_enhancements row, and every service line carries its own decision.

alter table preauthorization_enhancements
    drop constraint uq_preauthorization_enhancements_preauthorization_id;

alter table preauthorization_enhancements add column round_number integer not null default 1;
alter table preauthorization_enhancements add column approved_amount numeric(15, 2);
alter table preauthorization_enhancements add column decision_reason text;
alter table preauthorization_enhancements add column decided_by uuid;
alter table preauthorization_enhancements add column decided_at timestamptz;

alter table preauthorization_enhancements
    add constraint uq_preauthorization_enhancements_round unique (preauthorization_id, round_number);

alter table preauthorization_items add column decision varchar(20);
alter table preauthorization_items add column approved_amount numeric(15, 2);
alter table preauthorization_items add column decision_comment varchar(1000);

-- Existing single enhancements become round 1; carry an already-made pre-auth decision onto it.
update preauthorization_enhancements e
set approved_amount = p.approved_amount,
    decided_by      = p.decided_by,
    decided_at      = coalesce(p.decided_at, p.updated_date)
from preauthorizations p
where p.id = e.preauthorization_id
  and p.status <> 'PENDING';
