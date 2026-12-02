package com.amigoscode.equality.product;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/**
 * A label on a product: wireless, gaming, audio.
 *
 * <p>Exhibit: Tag does NOT override equals or hashCode, in start/ and in solution/. It uses
 * Object's: an object is only equal to itself. That is fine inside one transaction, because
 * Hibernate gives you one Java object per row there. It stops working as soon as you compare a Tag
 * from one transaction with a Tag from another. Task 6 shows both. Do not fix.
 */
@Entity
public class Tag {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    protected Tag() {
    }

    public Tag(String name) {
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    @Override
    public String toString() {
        return name;
    }
}
