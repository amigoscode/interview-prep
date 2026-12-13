package com.amigoscode.pool.product;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class Product {

    @Id
    private Long id;

    private String name;

    private long priceCents;

    private int weightGrams;

    private int stock;

    protected Product() {
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public long getPriceCents() {
        return priceCents;
    }

    public int getWeightGrams() {
        return weightGrams;
    }

    public int getStock() {
        return stock;
    }
}
