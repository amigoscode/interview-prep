package com.amigoscode.pool.cart;

public class CartNotFoundException extends RuntimeException {

    public CartNotFoundException(long cartId) {
        super("There is no cart " + cartId);
    }
}
