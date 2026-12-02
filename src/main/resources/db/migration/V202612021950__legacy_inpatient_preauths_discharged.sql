-- Inpatient pre-auths approved before the discharge journey existed were final approvals under the
-- old flow. Converting an inpatient pre-auth to a claim now requires DISCHARGE_APPROVED, so move
-- those legacy rows there; otherwise they could never be converted. Runs once, so it only touches
-- rows that exist at deploy time — new inpatient approvals still go through request/approve discharge.
update preauthorizations
set status = 'DISCHARGE_APPROVED'
where visit_type = 'INPATIENT'
  and status in ('APPROVED', 'PARTIALLY_APPROVED');
