package com.amigoscode.pool.cart;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ShippingController {

    private final ShippingService shipping;

    public ShippingController(ShippingService shipping) {
        this.shipping = shipping;
    }

    @GetMapping("/api/carts/{cartId}/shipping")
    public ShippingService.ShippingQuoteView shipping(@PathVariable long cartId) {
        return shipping.quote(cartId);
    }
}
