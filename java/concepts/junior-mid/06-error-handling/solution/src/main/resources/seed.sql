-- The known state. ./demo, ./inspect and every test start from exactly these five orders.
truncate table orders, order_lines restart identity;

insert into orders (reference, customer, street, city, postcode, total, status)
values ('PO-1001', 'Maria Jones', '12 Mill Lane', 'Leeds', 'LS1 4AB', 200.00, 'PENDING'),
       ('PO-1002', 'Ahmed Khan', '4 Park Row', 'Bristol', 'BS1 5LJ', 100.00, 'PENDING'),
       ('PO-1003', 'Sofia Rossi', '77 High Street', 'York', 'YO1 7HU', 60.00, 'PAID'),
       ('PO-1004', 'Liam Brown', '9 Castle Road', 'Cardiff', 'CF10 1BJ', 450.00, 'PAID'),
       ('PO-1005', 'Chen Wei', '31 Dock Street', 'Hull', 'HU1 3DL', 50.00, 'SHIPPED');

insert into order_lines (order_id, line_no, product, quantity)
values (1, 0, 'MONITOR', 1),
       (2, 0, 'KEYBOARD', 2),
       (3, 0, 'MOUSE', 3),
       (4, 0, 'MONITOR', 2),
       (4, 1, 'KEYBOARD', 1),
       (5, 0, 'KEYBOARD', 1);
