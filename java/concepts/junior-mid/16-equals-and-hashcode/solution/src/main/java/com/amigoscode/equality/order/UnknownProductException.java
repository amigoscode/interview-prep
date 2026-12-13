package com.amigoscode.equality.order;

public class UnknownProductException extends RuntimeException {

    public UnknownProductException(String sku) {
        super("No product with SKU " + sku);
    }
}
