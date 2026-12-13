package com.amigoscode.realdb.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Limit;

/**
 * The repository against a quick in-memory database. Flyway is off because the migrations do not
 * run on H2: Hibernate creates the tables from the entities instead.
 */
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class BookRepositoryTest {

    @Autowired
    BookRepository books;

    @Test
    void topRatedComesBestFirstAndUnratedBooksLast() {
        rated("Dune", "4.8");
        rated("Emma", "3.9");
        books.save(new Book("No Reviews Yet", Format.PAPERBACK, "fiction"));
        rated("Hamlet", "4.2");

        assertThat(books.findTopRated(Limit.of(3)))
                .extracting(Book::getTitle)
                .containsExactly("Dune", "Hamlet", "Emma");
    }

    @Test
    void savesAnAudiobook() {
        Book saved = books.saveAndFlush(new Book("Dune", Format.AUDIOBOOK, "fiction"));

        assertThat(books.findById(saved.getId())).get()
                .extracting(Book::getFormat)
                .isEqualTo(Format.AUDIOBOOK);
    }

    private void rated(String title, String rating) {
        Book book = books.save(new Book(title, Format.PAPERBACK, "fiction"));
        book.rate(new BigDecimal(rating));
    }
}
