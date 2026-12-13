package com.amigoscode.pool.checkout;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/carts/{id}/checkout                        the checkout (CheckoutService)
 * POST /api/carts/{id}/checkout?flow=one-transaction   the original version, kept for comparison
 */
@RestController
public class CheckoutController {

    private final CheckoutService checkout;
    private final OneTransactionCheckout oneTransaction;

    public CheckoutController(CheckoutService checkout, OneTransactionCheckout oneTransaction) {
        this.checkout = checkout;
        this.oneTransaction = oneTransaction;
    }

    @PostMapping("/api/carts/{cartId}/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckoutResult checkout(@PathVariable long cartId, @RequestParam(defaultValue = "") String flow) {
        return "one-transaction".equals(flow) ? oneTransaction.checkout(cartId) : checkout.checkout(cartId);
    }
}
