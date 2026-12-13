package com.amigoscode.kafkaordering.shipping;

import com.amigoscode.kafkaordering.order.OrderEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Takes {@code shipping.handling-ms} for every event. The tests replace it with one they control. */
@Component
public class SlowWarehouse implements Warehouse {

    private final long millis;

    public SlowWarehouse(@Value("${shipping.handling-ms}") long millis) {
        this.millis = millis;
    }

    @Override
    public void handle(OrderEvent event, int partition) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
