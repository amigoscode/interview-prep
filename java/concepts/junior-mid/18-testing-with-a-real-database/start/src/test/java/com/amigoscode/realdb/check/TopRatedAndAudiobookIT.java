package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.realdb.catalogue.Book;
import com.amigoscode.realdb.catalogue.Format;
import com.amigoscode.realdb.check.probe.Recording;
import com.amigoscode.realdb.check.probe.StudentSuite.Variant;
import com.amigoscode.realdb.check.support.ProductionTest;
import com.amigoscode.realdb.check.support.YourSuite;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/** Task 2: the repository tests run on Postgres, and the two bugs they find are fixed. */
@Tag("task2")
@TestMethodOrder(MethodOrderer.DisplayName.class)
class TopRatedAndAudiobookIT extends ProductionTest {

    @Test
    @DisplayName("Production: top rated lists the best rated books first, and never an unrated book ahead of a rated one (on Postgres)")
    void topRated() {
        rated("Dune", "4.8");
        catalogue.addBook("No Reviews Yet", Format.PAPERBACK, "fiction");
        rated("Emma", "3.9");
        catalogue.addBook("Brand New", Format.EBOOK, "fiction");
        rated("Hamlet", "4.2");

        List<Book> top = catalogue.topRated();

        assertThat(titles(top)).as("top rated").startsWith("Dune", "Hamlet", "Emma");
    }

    @Test
    @DisplayName("Production: an AUDIOBOOK can be added (on Postgres, with the Flyway migrations)")
    void audiobook() {
        expectNoError("Adding an AUDIOBOOK", () -> catalogue.addBook("Dune", Format.AUDIOBOOK, "fiction"));

        assertThat(jdbc.queryForObject("select count(*) from book where format = 'AUDIOBOOK'", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("Your suite: BookRepositoryTest runs on PostgreSQL, not H2")
    void bookRepositoryTestOnPostgres() {
        Recording.DatabaseInfo database = YourSuite.databaseOf("BookRepositoryTest");
        if (!database.isPostgres()) {
            fail("BookRepositoryTest ran on " + database.describe());
        }
    }

    @Test
    @DisplayName("Your suite: BookRepositoryTest's schema comes from the Flyway migrations, not from Hibernate")
    void bookRepositoryTestUsesTheMigrations() {
        Recording.DatabaseInfo database = YourSuite.databaseOf("BookRepositoryTest");
        if (!database.flywaySchema()) {
            fail("BookRepositoryTest's database has no flyway_schema_history table: Hibernate made the schema up"
                    + " from the entities.\nDatabase: " + database.describe());
        }
    }

    @Test
    @DisplayName("Your suite: catches the top rated bug (a test fails when findTopRated has no NULLS LAST)")
    void catchesTheTopRatedBug() {
        YourSuite.catches(Variant.TOP_RATED_BUG,
                "Save a book without a rating next to rated ones, and assert on the order findTopRated returns, on Postgres.");
    }

    @Test
    @DisplayName("Your suite: catches the missing migration (a test fails when the database rejects AUDIOBOOK)")
    void catchesTheMissingMigration() {
        YourSuite.catches(Variant.MISSING_MIGRATION_BUG,
                "Save an AUDIOBOOK in a test that runs on Postgres with the Flyway schema.");
    }

    private void rated(String title, String rating) {
        Book book = catalogue.addBook(title, Format.PAPERBACK, "fiction");
        catalogue.rate(book.getId(), new BigDecimal(rating));
    }
}
