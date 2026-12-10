package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 10: listing books costs the same number of SQL statements with 10 books or 20. With the
 * N+1 problem every extra book (its reviews) and every extra author adds a statement.
 * ?size=100 makes sure every book is on the one page, with or without pagination.
 */
class Task10NPlusOneCheck extends CheckBase {

    private long statementsToListBooks() {
        clearCaches();
        return statementsDuring(() -> assertThat(get("/api/books?size=100").status()).isEqualTo(200));
    }

    @Test
    void moreBooksByTheSameAuthorsDoNotAddStatements() {
        long withTenBooks = statementsToListBooks();

        for (long author = 1; author <= 5; author++) {
            for (int i = 0; i < 2; i++) {
                insertReview(insertBook(unique("Book"), "Horror", author), 4);
            }
        }
        long withTwentyBooks = statementsToListBooks();

        assertThat(withTwentyBooks).as("statements with 20 books vs 10").isEqualTo(withTenBooks);
    }

    @Test
    void moreAuthorsDoNotAddStatements() {
        long withFiveAuthors = statementsToListBooks();

        for (int a = 0; a < 5; a++) {
            long author = insertAuthor(unique("Author"));
            for (int i = 0; i < 2; i++) {
                insertReview(insertBook(unique("Book"), "Horror", author), 4);
            }
        }
        long withTenAuthors = statementsToListBooks();

        assertThat(withTenAuthors).as("statements with 10 authors vs 5").isEqualTo(withFiveAuthors);
    }

}
