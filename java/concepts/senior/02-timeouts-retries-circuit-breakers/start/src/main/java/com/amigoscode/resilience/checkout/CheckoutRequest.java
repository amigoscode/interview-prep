package com.amigoscode.resilience.checkout;

/** POST /api/checkout {"sku":"sku-1","cardToken":"tok_visa"} */
public record CheckoutRequest(String sku, String cardToken) {
}
