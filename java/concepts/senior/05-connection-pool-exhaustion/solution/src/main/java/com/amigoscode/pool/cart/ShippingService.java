package com.amigoscode.pool.cart;

import com.amigoscode.pool.provider.ShippingClient;
import com.amigoscode.pool.provider.ShippingQuote;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * A shipping quote for a cart: what is in it, how heavy it is, and what the provider charges to
 * send it. The provider is slow, so this must not hold a database connection while it asks.
 */
@Service
public class ShippingService {

    public record Line(String product, int quantity) {
    }

    public record ShippingQuoteView(long cartId, List<Line> items, int weightGrams, String carrier, long priceCents) {
    }

    private final CartRepository carts;
    private final ShippingClient shipping;

    public ShippingService(CartRepository carts, ShippingClient shipping) {
        this.carts = carts;
        this.shipping = shipping;
    }

    public ShippingQuoteView quote(long cartId) {
        // Task 3: one query loads everything, the connection goes back to the pool when it returns.
        Cart cart = carts.findWithItemsAndProducts(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
        List<Line> lines = cart.getItems().stream()
                .map(item -> new Line(item.getProduct().getName(), item.getQuantity()))
                .toList();
        int grams = cart.getItems().stream()
                .mapToInt(item -> item.getProduct().getWeightGrams() * item.getQuantity())
                .sum();

        ShippingQuote quote = shipping.quote(grams);    // the slow HTTP call: no connection held
        return new ShippingQuoteView(cartId, lines, grams, quote.carrier(), quote.priceCents());
    }
}
