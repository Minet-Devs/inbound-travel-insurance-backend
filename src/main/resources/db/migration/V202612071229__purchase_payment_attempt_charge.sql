-- What was actually charged at Tingg for an attempt (the application price converted at the live rate).
alter table purchase_payment_attempts add column amount        numeric(14, 2);
alter table purchase_payment_attempts add column currency      varchar(3);
alter table purchase_payment_attempts add column exchange_rate numeric(18, 8);
