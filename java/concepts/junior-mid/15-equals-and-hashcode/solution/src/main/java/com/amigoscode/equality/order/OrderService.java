package com.amigoscode.equality.order;

import com.amigoscode.equality.product.Product;
import com.amigoscode.equality.product.ProductRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Places orders. Nothing to change here: the bugs are in the equals and hashCode of the entities. */
@Service
public class OrderService {

    private final OrderRepository orders;
    private final ProductRepository products;

    public OrderService(OrderRepository orders, ProductRepository products) {
        this.orders = orders;
        this.products = products;
    }

    /**
     * Creates the order with one line item per requested line and saves it. Then it drops every
     * line the warehouse cannot deliver. That happens after the save on purpose: the stock
     * reservation is made with the order number, which only exists once the order is saved.
     */
    @Transactional
    public Order placeOrder(String customer, List<OrderLine> lines) {
        Order order = new Order(customer);
        for (OrderLine line : lines) {
            Product product = products.findBySku(line.sku()).orElseThrow(() -> new UnknownProductException(line.sku()));
            order.add(product, line.quantity());
        }

        orders.save(order); // INSERTs the order and its items now: every item gets its id here

        for (LineItem item : List.copyOf(order.getItems())) {
            if (item.getProduct().getStock() < item.getQuantity()) {
                order.remove(item); // out of stock: orphanRemoval deletes the row at commit
            }
        }
        return order;
    }
}
