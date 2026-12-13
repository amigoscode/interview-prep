package com.amigoscode.errors.order;

import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    // TODO Task 2: "DONE" is not a status. What does valueOf do with it, and whose mistake is that?
    @GetMapping
    public List<OrderResponse> list(@RequestParam(required = false) String status) {
        return service.list(status == null ? null : OrderStatus.valueOf(status)).stream().map(OrderResponse::from).toList();
    }

    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable long id) {
        return OrderResponse.from(service.get(id));
    }

    // TODO Task 4: OrderRequest is full of rules. Is anybody checking them?
    @PostMapping
    public ResponseEntity<OrderResponse> create(@RequestBody OrderRequest request) {
        Order order = service.create(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(order.getId())
                .toUri();
        return ResponseEntity.created(location).body(OrderResponse.from(order));
    }

    @PostMapping("/{id}/cancel")
    public OrderResponse cancel(@PathVariable long id) {
        return OrderResponse.from(service.cancel(id));
    }

    /** For the reporting screen. With status=CANCELLED it hits the bug in OrderService.averageTotal. */
    @GetMapping("/average-total")
    public AverageTotal averageTotal(@RequestParam OrderStatus status) {
        return service.averageTotal(status);
    }
}
