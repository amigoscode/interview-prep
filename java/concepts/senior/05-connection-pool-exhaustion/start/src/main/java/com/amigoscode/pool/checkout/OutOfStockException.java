package com.amigoscode.pool.checkout;

public class OutOfStockException extends RuntimeException {

    public OutOfStockException(long cartId) {
        super("Not enough stock for everything in cart " + cartId);
    }
}
