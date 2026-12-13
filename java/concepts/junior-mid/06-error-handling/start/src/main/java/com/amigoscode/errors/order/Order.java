package com.amigoscode.errors.order;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The customer's own purchase-order number. Unique: two orders cannot share one. */
    private String reference;

    private String customer;

    private String street;

    private String city;

    private String postcode;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "order_lines", joinColumns = @JoinColumn(name = "order_id"))
    @OrderColumn(name = "line_no")
    private List<Line> lines = new ArrayList<>();

    /** Worked out by the server: the sum of unit price times quantity over every line. */
    private BigDecimal total = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    private OrderStatus status = OrderStatus.PENDING;

    protected Order() {
    }

    public Order(String reference, String customer, String street, String city, String postcode) {
        this.reference = reference;
        this.customer = customer;
        this.street = street;
        this.city = city;
        this.postcode = postcode;
    }

    public void addLine(Product product, int quantity) {
        lines.add(new Line(product, quantity));
        recalculateTotal();
    }

    private void recalculateTotal() {
        total = BigDecimal.ZERO;
        for (Line line : lines) {
            total = total.add(line.getProduct().price().multiply(BigDecimal.valueOf(line.getQuantity())));
        }
    }

    /**
     * PENDING and PAID orders can be cancelled. Cancelling a CANCELLED order changes nothing.
     * A SHIPPED order has left the warehouse: too late.
     */
    public void cancel() {
        // TODO Task 2: IllegalStateException is thrown by all sorts of code. What does this one mean for the client?
        if (status == OrderStatus.SHIPPED) {
            throw new IllegalStateException("Order " + id + " is SHIPPED and cannot be cancelled");
        }
        status = OrderStatus.CANCELLED;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getReference() {
        return reference;
    }

    public String getCustomer() {
        return customer;
    }

    public String getStreet() {
        return street;
    }

    public String getCity() {
        return city;
    }

    public String getPostcode() {
        return postcode;
    }

    public List<Line> getLines() {
        return lines;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public void setStatus(OrderStatus status) {
        this.status = status;
    }
}
