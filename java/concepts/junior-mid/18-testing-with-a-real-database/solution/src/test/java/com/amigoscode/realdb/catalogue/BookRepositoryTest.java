package com.amigoscode.realdb.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.support.PostgresTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Limit;

/** The repository against real Postgres, with the schema from the Flyway migrations. */
@DataJpaTest
class BookRepositoryTest extends PostgresTest {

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
