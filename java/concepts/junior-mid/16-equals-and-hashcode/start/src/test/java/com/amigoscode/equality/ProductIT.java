package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.db.SqlRecorder;
import com.amigoscode.equality.order.LineItem;
import com.amigoscode.equality.order.Order;
import com.amigoscode.equality.product.Product;
import com.amigoscode.equality.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 7: Product has a business key, its SKU. */
@Tag("task7")
class ProductIT extends IntegrationTest {

    @Test
    @DisplayName("Product: putting loaded products in a HashSet sends no SQL (hashCode does not load the lazy tags)")
    void hashingSendsNoSql() {
        inTransaction(() -> {
            List<Product> all = products.findAll();

            SqlRecorder.start();
            Set<Product> set = new HashSet<>(all);
            List<String> sql = SqlRecorder.stop();

            assertThat(set).hasSize(3);
            assertThat(sql).as("SQL sent while adding 3 products to a HashSet").isEmpty();
        });
    }

    @Test
    @DisplayName("Product: products can be put in a HashSet after their transaction has ended (no LazyInitializationException)")
    void hashingWorksAfterTheTransaction() {
        List<Product> all = inTransaction(() -> products.findAll());

        assertThatCode(() -> new HashSet<>(all)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Product: a product is equal to a Hibernate proxy of the same row, in both directions")
    void equalToItsProxyBothWays() {
        Product keyboard = inTransaction(() -> products.findBySku(ShopData.KEYBOARD).orElseThrow());

        inTransaction(() -> {
            Product proxy = em.getReference(Product.class, keyboard.getId());

            assertThat(keyboard.equals(proxy)).as("keyboard.equals(proxy), proxy class " + proxy.getClass().getSimpleName()).isTrue();
            assertThat(proxy.equals(keyboard)).as("proxy.equals(keyboard)").isTrue();
        });
    }

    @Test
    @DisplayName("Product: the products of an order (lazy proxies) contain the same product loaded by the catalogue in another transaction")
    void foundAmongTheProductsOfAnOrder() {
        long orderId = ShopData.insertOrder(jdbc, "ana", ShopData.KEYBOARD, ShopData.MOUSE);
        Product keyboard = inTransaction(() -> products.findBySku(ShopData.KEYBOARD).orElseThrow());

        inTransaction(() -> {
            Order order = em.find(Order.class, orderId);
            Set<Product> inOrder = order.getItems().stream().map(LineItem::getProduct).collect(Collectors.toSet());

            assertThat(inOrder.contains(keyboard)).as("products in the order contain the keyboard").isTrue();
        });
    }

    @Test
    @DisplayName("Product: a new product is still found in its HashSet after the save gave it an id")
    void stillFoundAfterTheIdIsAssigned() {
        inTransaction(() -> {
            Product cable = new Product("CABLE-01", "USB-C cable", new BigDecimal("9.00"), 100);
            Set<Product> newProducts = new HashSet<>(Set.of(cable));

            em.persist(cable);

            assertThat(cable.getId()).as("id after persist").isNotNull();
            assertThat(newProducts.contains(cable)).as("newProducts.contains(cable)").isTrue();
        });
    }
}
