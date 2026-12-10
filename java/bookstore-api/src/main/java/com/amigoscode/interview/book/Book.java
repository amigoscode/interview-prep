package com.amigoscode.interview.book;

import com.amigoscode.interview.author.Author;
import com.amigoscode.interview.category.Category;
import com.amigoscode.interview.review.Review;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Entity
@Table(name = "books")
@Getter
@Setter
@NoArgsConstructor
public class Book {

    // Read-only in JSON: a client cannot pick the id on create, so POST can never overwrite a book.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long id;

    @NotBlank
    private String title;

    @NotBlank
    private String isbn;

    private String genre;

    // @Positive alone lets null through; a book without a price is not "greater than 0".
    @NotNull
    @Positive
    private BigDecimal price;

    private LocalDate publishedDate;

    // Still EAGER (the JPA default for @ManyToOne) because the entity is serialized directly; the
    // repository fetches it with a join (@EntityGraph) so it never costs a query per book.
    @ManyToOne
    @JoinColumn(name = "author_id")
    @JsonIgnoreProperties({"books"})
    private Author author;

    // Reviews belong to their book: deleting the book deletes them (no FK violation).
    // @BatchSize turns "one query per book" into one query per page when they are serialized.
    @OneToMany(mappedBy = "book", cascade = CascadeType.REMOVE)
    @BatchSize(size = 100)
    @JsonIgnoreProperties({"book"})
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private List<Review> reviews = new ArrayList<>();

    // Book owns the many-to-many: the join table is written from this side.
    @ManyToMany
    @JoinTable(
            name = "book_categories",
            joinColumns = @JoinColumn(name = "book_id"),
            inverseJoinColumns = @JoinColumn(name = "category_id"))
    @OrderBy("name")
    @BatchSize(size = 100)
    @JsonIgnoreProperties({"books"})
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Set<Category> categories = new LinkedHashSet<>();

}
