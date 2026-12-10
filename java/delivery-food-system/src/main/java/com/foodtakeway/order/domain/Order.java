package com.foodtakeway.order.domain;

import lombok.Getter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

@Document("orders")
@Getter
public class Order {

    @Id
    private final String orderId;
    private final String userEmail;
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal amount;
    private OrderStatus status;
    @Version
    private Long version;

    // Used by Spring Data when it reads an order back from MongoDB.
    Order(String orderId, String userEmail, BigDecimal amount, OrderStatus status, Long version) {
        this.orderId = Objects.requireNonNull(orderId, "orderId");
        this.userEmail = Objects.requireNonNull(userEmail, "userEmail");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = Objects.requireNonNull(status, "status");
        this.version = version;
    }

    /** A new order, not processed yet, with a fresh id that cannot collide (see newOrderId). */
    public static Order place(String userEmail, BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive, was " + amount);
        }
        return new Order(newOrderId(), userEmail, amount, OrderStatus.PLACED, null);
    }

    /** "ORD-" + a random UUID: unique without coordination, readable, and the prefix says what it is. */
    static String newOrderId() {
        return "ORD-" + UUID.randomUUID();
    }

    public boolean isProcessed() {
        return status == OrderStatus.PROCESSED;
    }

    public void applyDiscount(DiscountPolicy discountPolicy) {
        requireNotProcessed();
        amount = discountPolicy.apply(amount);
    }

    public void markProcessed() {
        requireNotProcessed();
        status = OrderStatus.PROCESSED;
    }

    private void requireNotProcessed() {
        if (isProcessed()) {
            throw new IllegalStateException("Order " + orderId + " is already processed");
        }
    }

    // This method should stay as it is. Just pretend it is a long time operation we need to do.
    public void longRunningOrderProcess() {
        try {
            Thread.sleep(10000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }
}
