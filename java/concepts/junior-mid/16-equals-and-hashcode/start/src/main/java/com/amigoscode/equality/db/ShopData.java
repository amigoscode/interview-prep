package com.amigoscode.equality.db;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Puts the database back to the same three products and no orders. ./demo, ./inspect and every
 * integration test call it first, so every run starts from the same state. Nothing to change here.
 */
public final class ShopData {

    public static final String KEYBOARD = "KEYBOARD-01";
    public static final String MOUSE = "MOUSE-01";
    /** Out of stock. */
    public static final String HEADSET = "HEADSET-01";

    private ShopData() {
    }

    public static void reset(JdbcTemplate jdbc) {
        jdbc.execute("truncate table line_item, orders, product_tag, product, tag restart identity");
        jdbc.update("insert into tag (name) values ('wireless'), ('gaming'), ('audio')");
        jdbc.update("""
                insert into product (sku, name, price, stock) values
                    ('KEYBOARD-01', 'Mechanical keyboard', 89.00, 10),
                    ('MOUSE-01',    'Wireless mouse',      39.00, 10),
                    ('HEADSET-01',  'Wireless headset',    59.00, 0)
                """);
        jdbc.update("""
                insert into product_tag (product_id, tag_id)
                select p.id, t.id
                  from (values ('KEYBOARD-01', 'gaming'),
                               ('MOUSE-01',    'wireless'), ('MOUSE-01',   'gaming'),
                               ('HEADSET-01',  'wireless'), ('HEADSET-01', 'audio')) as pt (sku, tag)
                  join product p on p.sku = pt.sku
                  join tag t on t.name = pt.tag
                """);
    }

    /** Saves an order with one line item per SKU, with plain SQL. Returns the order id. */
    public static long insertOrder(JdbcTemplate jdbc, String customer, String... skus) {
        long orderId = jdbc.queryForObject("insert into orders (customer) values (?) returning id", Long.class, customer);
        for (String sku : skus) {
            jdbc.update("insert into line_item (order_id, product_id, quantity) select ?, id, 1 from product where sku = ?",
                    orderId, sku);
        }
        return orderId;
    }
}
