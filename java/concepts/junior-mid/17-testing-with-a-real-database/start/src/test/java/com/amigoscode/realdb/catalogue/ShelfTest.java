package com.amigoscode.realdb.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.format_sql=true"}) // left over from debugging a query
class ShelfTest {

    @Autowired
    BookRepository books;

    @Test
    void shelfListsBooksInTheOrderTheyWereAdded() {
        books.save(new Book("Beloved", Format.PAPERBACK, "fiction"));
        books.save(new Book("Middlemarch", Format.HARDCOVER, "fiction"));
        books.save(new Book("Rebecca", Format.EBOOK, "fiction"));
        books.save(new Book("Ariel", Format.PAPERBACK, "poetry"));

        assertThat(books.findByShelf("fiction"))
                .extracting(Book::getTitle)
                .containsExactly("Beloved", "Middlemarch", "Rebecca");
    }
}
