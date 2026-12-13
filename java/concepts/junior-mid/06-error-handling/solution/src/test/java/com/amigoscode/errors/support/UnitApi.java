package com.amigoscode.errors.support;

import com.amigoscode.errors.ApiExceptionHandler;
import com.amigoscode.errors.order.Order;
import com.amigoscode.errors.order.OrderController;
import com.amigoscode.errors.order.OrderService;
import com.amigoscode.errors.order.OrderStatus;
import com.amigoscode.errors.order.Product;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * The controller, the service and the exception handler wired together by hand: no Spring context,
 * no database, no network. The repository is InMemoryOrders. A whole test class runs in milliseconds.
 *
 * It starts with three orders: 1 PO-1001 PENDING (Maria) | 2 PO-1002 PAID | 3 PO-1003 SHIPPED
 */
public final class UnitApi {

    public static final String VALID_ORDER = """
            {"customer": "Nina Patel", "reference": "PO-2001",
             "address": {"street": "8 Queen Square", "city": "Bath", "postcode": "BA1 2HN"},
             "lines": [{"product": "MOUSE", "quantity": 2}]}
            """;

    public final InMemoryOrders orders = new InMemoryOrders();
    private final MockMvc mvc;

    public UnitApi() {
        orders.save(order("PO-1001", "Maria Jones", OrderStatus.PENDING, Product.MONITOR));
        orders.save(order("PO-1002", "Liam Brown", OrderStatus.PAID, Product.KEYBOARD));
        orders.save(order("PO-1003", "Chen Wei", OrderStatus.SHIPPED, Product.MOUSE));

        mvc = MockMvcBuilders.standaloneSetup(new OrderController(new OrderService(orders)))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    private static Order order(String reference, String customer, OrderStatus status, Product product) {
        Order order = new Order(reference, customer, "1 Test Street", "Leeds", "LS1 1AA");
        order.addLine(product, 1);
        order.setStatus(status);
        return order;
    }

    public Order order(long id) {
        return orders.findById(id).orElseThrow();
    }

    public ResultActions get(String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path));
    }

    public ResultActions post(String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(path));
    }

    public ResultActions post(String path, String json) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
