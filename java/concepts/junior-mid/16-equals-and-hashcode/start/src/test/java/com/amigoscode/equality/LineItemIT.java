package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.db.SqlRecorder;
import com.amigoscode.equality.order.LineItem;
import com.amigoscode.equality.order.Order;
import com.amigoscode.equality.order.OrderLine;
import com.amigoscode.equality.product.Product;
import com.amigoscode.equality.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 5: LineItem has no business key. Its id is assigned by the database, during the save. */
@Tag("task5")
class LineItemIT extends IntegrationTest {

    @Test
    @DisplayName("LineItem: two new line items added to an order before it is saved are both saved")
    void twoNewItemsAreBothSaved() {
        orderService.placeOrder("ana", List.of(new OrderLine(ShopData.KEYBOARD, 1), new OrderLine(ShopData.MOUSE, 2)));

        assertThat(lineItemRows()).as("rows in line_item for 2 ordered lines").isEqualTo(2);
    }

    @Test
    @DisplayName("LineItem: an out-of-stock line removed after the order was saved is really removed: its row is deleted")
    void removedAfterTheSave() {
        Order order = orderService.placeOrder("ana", List.of(new OrderLine(ShopData.HEADSET, 1)));

        assertThat(order.getItems()).as("items left in the order").isEmpty();
        assertThat(lineItemRows()).as("rows in line_item").isZero();
    }

    @Test
    @DisplayName("LineItem: an item is still found in order.getItems() after the save gave it an id")
    void stillFoundAfterTheIdIsAssigned() {
        inTransaction(() -> {
            Product keyboard = products.findBySku(ShopData.KEYBOARD).orElseThrow();
            Order order = new Order("ana");
            LineItem item = order.add(keyboard, 1);

            em.persist(order);

            assertThat(item.getId()).as("id after persist").isNotNull();
            assertThat(order.getItems().contains(item)).as("order.getItems().contains(item)").isTrue();
        });
    }

    @Test
    @DisplayName("LineItem: the same row loaded in two transactions gives two objects that are equal (already passing: keep it that way)")
    void sameRowInTwoTransactionsIsEqual() {
        long orderId = ShopData.insertOrder(jdbc, "ana", ShopData.KEYBOARD);
        long itemId = jdbc.queryForObject("select id from line_item where order_id = ?", Long.class, orderId);

        LineItem first = inTransaction(() -> em.find(LineItem.class, itemId));
        LineItem second = inTransaction(() -> em.find(LineItem.class, itemId));

        assertThat(first).as("two loads, two Java objects").isNotSameAs(second);
        assertThat(first.equals(second)).as("first.equals(second)").isTrue();
    }

    @Test
    @DisplayName("LineItem: an item is equal to a Hibernate proxy of the same row, and comparing them does not load the row")
    void equalToItsProxyWithoutLoadingIt() {
        long orderId = ShopData.insertOrder(jdbc, "ana", ShopData.KEYBOARD);
        long itemId = jdbc.queryForObject("select id from line_item where order_id = ?", Long.class, orderId);
        LineItem loaded = inTransaction(() -> em.find(LineItem.class, itemId));

        inTransaction(() -> {
            LineItem proxy = em.getReference(LineItem.class, itemId);

            SqlRecorder.start();
            boolean equal = loaded.equals(proxy);
            List<String> sql = SqlRecorder.stop();

            assertThat(equal).as("loaded.equals(proxy), proxy class " + proxy.getClass().getSimpleName()).isTrue();
            assertThat(sql).as("SQL sent by loaded.equals(proxy)").isEmpty();
        });
    }
}
