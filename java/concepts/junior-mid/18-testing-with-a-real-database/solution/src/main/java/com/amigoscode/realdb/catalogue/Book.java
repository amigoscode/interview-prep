package com.amigoscode.realdb.catalogue;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "book")
public class Book {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Format format;

    /** Average review score from 1.0 to 5.0. Null until the book has its first review. */
    @Column(precision = 2, scale = 1)
    private BigDecimal rating;

    @Column(nullable = false)
    private String shelf;

    @Column(name = "added_at", nullable = false)
    private Instant addedAt;

    protected Book() {
    }

    public Book(String title, Format format, String shelf) {
        this.title = title;
        this.format = format;
        this.shelf = shelf;
        this.addedAt = Instant.now();
    }

    public void rate(BigDecimal rating) {
        this.rating = rating;
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public Format getFormat() {
        return format;
    }

    public BigDecimal getRating() {
        return rating;
    }

    public String getShelf() {
        return shelf;
    }

    public Instant getAddedAt() {
        return addedAt;
    }

    @Override
    public String toString() {
        return title;
    }
}
