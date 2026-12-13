package com.amigoscode.kafkaretries.fulfilment;

import com.amigoscode.kafkaretries.order.OrderEvent;

/** The warehouse system the fulfilment service calls for every event. */
public interface Warehouse {

    /**
     * Reserves stock for a placed order, or releases it for a cancelled one. Calling it twice for
     * the same event changes nothing the second time.
     *
     * @throws WarehouseTimeoutException when the warehouse does not answer in time
     */
    void apply(OrderEvent event);
}
