-- The starting data: three invoices for each merchant. ./demo and every test begin from here.
truncate table invoice restart identity;

insert into invoice (merchant_id, number, customer, amount_cents, status, updated_by)
values ('merchant-a', 'A-1001', 'Hill Road Florist',  12000, 'ISSUED', 'alice'),
       ('merchant-a', 'A-1002', 'Garden Cafe',          7550, 'PAID',   'alice'),
       ('merchant-a', 'A-1003', 'Bike Repair Shop',    31000, 'DRAFT',  'alice'),
       ('merchant-b', 'B-2001', 'Riverside Gym',       99000, 'ISSUED', 'bob'),
       ('merchant-b', 'B-2002', 'Book Corner',          4500, 'PAID',   'bob'),
       ('merchant-b', 'B-2003', 'Town Dental Clinic', 120000, 'ISSUED', 'bob');
