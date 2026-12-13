package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.catalogue.Book;
import com.amigoscode.realdb.catalogue.Format;
import com.amigoscode.realdb.check.probe.StudentSuite.Variant;
import com.amigoscode.realdb.check.support.ProductionTest;
import com.amigoscode.realdb.check.support.YourSuite;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/** Task 7: an order you rely on is an ORDER BY you wrote, and a test that would notice without it. */
@Tag("task7")
@TestMethodOrder(MethodOrderer.DisplayName.class)
class ShelfOrderIT extends ProductionTest {

    @Test
    @DisplayName("Production: a shelf lists its books in the order they were added, also after one of them is updated (on Postgres)")
    void shelfOrderAfterAnUpdate() {
        Book beloved = catalogue.addBook("Beloved", Format.PAPERBACK, "fiction");
        catalogue.addBook("Middlemarch", Format.HARDCOVER, "fiction");
        catalogue.addBook("Rebecca", Format.EBOOK, "fiction");
        catalogue.rate(beloved.getId(), new BigDecimal("4.5"));

        assertThat(titles(catalogue.shelf("fiction"))).containsExactly("Beloved", "Middlemarch", "Rebecca");
    }

    @Test
    @DisplayName("Your suite: catches the missing ORDER BY (a test fails when findByShelf has no ORDER BY)")
    void catchesTheMissingOrderBy() {
        YourSuite.catches(Variant.SHELF_ORDER_BUG,
                "On Postgres, update one of the books (rate it) before you read the shelf, and assert on the order.");
    }
}
