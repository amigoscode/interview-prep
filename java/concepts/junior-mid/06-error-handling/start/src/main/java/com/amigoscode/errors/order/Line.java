package com.amigoscode.errors.order;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

/** One line of an order, stored in the order_lines table. */
@Embeddable
public class Line {

    @Enumerated(EnumType.STRING)
    private Product product;

    private int quantity;

    protected Line() {
    }

    public Line(Product product, int quantity) {
        this.product = product;
        this.quantity = quantity;
    }

    public Product getProduct() {
        return product;
    }

    public int getQuantity() {
        return quantity;
    }
}
