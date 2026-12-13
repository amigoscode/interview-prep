package com.amigoscode.pool.cart;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import java.util.ArrayList;
import java.util.List;

@Entity
public class Cart {

    @Id
    private Long id;

    private String customer;

    /** Lazy, like every @OneToMany by default: loaded the first time someone calls getItems() on it. */
    @OneToMany(mappedBy = "cart")
    @OrderBy("id")
    private List<CartItem> items = new ArrayList<>();

    protected Cart() {
    }

    public Long getId() {
        return id;
    }

    public String getCustomer() {
        return customer;
    }

    public List<CartItem> getItems() {
        return items;
    }
}
