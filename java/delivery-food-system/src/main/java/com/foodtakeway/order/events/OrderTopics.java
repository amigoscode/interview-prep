package com.foodtakeway.order.events;

public final class OrderTopics {

    public static final String ORDER_PLACED = "orders.placed";
    public static final String ORDER_PROCESSED = "orders.processed";
    /** Where an OrderPlacedEvent goes when processing keeps failing (DeadLetterPublishingRecoverer's default naming in Spring Kafka 3). */
    public static final String ORDER_PLACED_DLT = ORDER_PLACED + "-dlt";

    private OrderTopics() {
    }
}
