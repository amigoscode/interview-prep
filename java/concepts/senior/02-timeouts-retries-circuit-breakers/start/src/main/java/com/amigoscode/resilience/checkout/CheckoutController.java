package com.amigoscode.resilience.checkout;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/checkout")
public class CheckoutController {

    private final CheckoutService checkout;

    public CheckoutController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    /**
     * POST /api/checkout {"sku":"sku-1","cardToken":"tok_visa"}. An optional Idempotency-Key header
     * from the caller is passed on to the provider (see ../../junior-mid/09-idempotency/).
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Order checkout(@RequestBody CheckoutRequest request,
                          @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return checkout.checkout(request.sku(), request.cardToken(), idempotencyKey);
    }
}
