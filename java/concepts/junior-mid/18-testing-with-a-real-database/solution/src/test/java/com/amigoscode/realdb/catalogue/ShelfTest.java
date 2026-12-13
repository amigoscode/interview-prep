package com.amigoscode.realdb.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.support.PostgresTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest
class ShelfTest extends PostgresTest {

    @Autowired
    BookRepository books;

    @Test
    void shelfListsBooksInTheOrderTheyWereAdded() {
        Book beloved = books.save(new Book("Beloved", Format.PAPERBACK, "fiction"));
        books.save(new Book("Middlemarch", Format.HARDCOVER, "fiction"));
        books.save(new Book("Rebecca", Format.EBOOK, "fiction"));
        books.save(new Book("Ariel", Format.PAPERBACK, "poetry"));

        // An UPDATE. Postgres writes the new version of the row after the others, so a query
        // without ORDER BY now returns Beloved last. H2 would still return it first.
        beloved.rate(new BigDecimal("4.5"));

        assertThat(books.findByShelf("fiction"))
                .extracting(Book::getTitle)
                .containsExactly("Beloved", "Middlemarch", "Rebecca");
    }
}
