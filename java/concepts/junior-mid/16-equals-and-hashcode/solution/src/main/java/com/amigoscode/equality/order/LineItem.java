package com.amigoscode.equality.order;

import com.amigoscode.equality.product.Product;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * One line of an order: a product and a quantity. It has no business key of its own (the same
 * product can be ordered twice), so the only thing that identifies it is its id, and the database
 * assigns the id when the row is inserted.
 */
@Entity
@Table(name = "line_item")
public class LineItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id")
    private Product product;

    private int quantity;

    protected LineItem() {
    }

    LineItem(Order order, Product product, int quantity) {
        this.order = order;
        this.product = product;
        this.quantity = quantity;
    }

    public Long getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public Product getProduct() {
        return product;
    }

    public int getQuantity() {
        return quantity;
    }

    // Task 5: the id, with a hashCode that does not use it.
    //  - Two items are equal only when both have an id and it is the same id. A new item (id null)
    //    is equal to nothing but itself.
    //  - hashCode is the same for every LineItem, before and after the id is assigned, so an item
    //    never moves to another bucket. The price: every LineItem in a HashSet shares one bucket.
    //    Fine for the handful of items in one order, wrong for a Set of a million.
    //  - instanceof and getId() so it also works on a Hibernate proxy. getId() on a proxy returns
    //    the id without loading the row.
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof LineItem other)) {
            return false;
        }
        return id != null && id.equals(other.getId());
    }

    @Override
    public int hashCode() {
        return LineItem.class.hashCode();
    }

    @Override
    public String toString() {
        // product.getId(), not getSku(): on a proxy the id is known without loading the row.
        return "LineItem#" + (id == null ? "new" : id) + " (" + quantity + " x product " + product.getId() + ")";
    }
}
