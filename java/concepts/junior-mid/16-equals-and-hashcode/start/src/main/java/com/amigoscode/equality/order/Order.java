package com.amigoscode.equality.order;

import com.amigoscode.equality.product.Product;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * An order and its line items. The items are a {@code Set}, so every add and remove goes through
 * LineItem.hashCode and LineItem.equals.
 *
 * <p>Order itself does not override equals or hashCode: nothing puts orders in a Set or compares
 * two of them. Nothing to change here.
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String customer;

    // orphanRemoval: an item removed from this Set is deleted from the database when the
    // transaction commits. Only if it really leaves the Set.
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<LineItem> items = new HashSet<>();

    protected Order() {
    }

    public Order(String customer) {
        this.customer = customer;
    }

    public Long getId() {
        return id;
    }

    public String getCustomer() {
        return customer;
    }

    /** Adds a new line item. Returns it, whether or not the Set accepted it. */
    public LineItem add(Product product, int quantity) {
        LineItem item = new LineItem(this, product, quantity);
        items.add(item);
        return item;
    }

    /** Returns false when the Set did not find the item, and so did not remove it. */
    public boolean remove(LineItem item) {
        return items.remove(item);
    }

    public Set<LineItem> getItems() {
        return Collections.unmodifiableSet(items);
    }

    /** The Set Hibernate manages, so ./inspect can show its buckets. */
    public Set<LineItem> backingSet() {
        return items;
    }
}
