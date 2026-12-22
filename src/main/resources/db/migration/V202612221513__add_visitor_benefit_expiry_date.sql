-- Benefit expiry: the visitor's date_in plus 90 days.
alter table visitor_benefits add column expiry_date date;

update visitor_benefits vb
set expiry_date = v.date_in + 90
from visitors v
where v.id = vb.visitor_id;

alter table visitor_benefits alter column expiry_date set not null;
