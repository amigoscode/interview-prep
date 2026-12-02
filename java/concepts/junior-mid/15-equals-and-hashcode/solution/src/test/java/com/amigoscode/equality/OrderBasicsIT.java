package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.order.OrderLine;
import com.amigoscode.equality.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Baseline: one order with one line works. Passes from the start and must stay green. */
@Tag("baseline")
class OrderBasicsIT extends IntegrationTest {

    @Test
    @DisplayName("An order placed with one line is saved with that line")
    void oneLineIsSaved() {
        orderService.placeOrder("ana", List.of(new OrderLine(ShopData.KEYBOARD, 2)));

        assertThat(jdbc.queryForList("""
                select p.sku, li.quantity from line_item li join product p on p.id = li.product_id
                """)).as("rows in line_item").containsExactly(java.util.Map.of("sku", ShopData.KEYBOARD, "quantity", 2));
    }
}
