package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 10: listing books must cost the same number of SQL statements whether there are 10 books
 * or 20. Before the fix it was 1 (books) + 1 per author + 1 per book (reviews, while serializing).
 */
class Task10NPlusOneTest extends ApiTestBase {

    private long statementsToList(String path) {
        clearCaches();
        return statementsDuring(() -> assertThat(get(path).status()).isEqualTo(200));
    }

    private void addAuthorsWithBooksAndReviews(int authors) {
        for (int a = 0; a < authors; a++) {
            long author = createAuthor(unique("Author"));
            for (int b = 0; b < 2; b++) {
                long book = createBook(unique("Book"), "Horror", author);
                createReview(book, 4);
            }
        }
    }

    @Test
    void listingBooksDoesNotRunAQueryPerBookOrPerAuthor() {
        long withTenBooks = statementsToList("/api/books?size=100");

        addAuthorsWithBooksAndReviews(5);
        long withTwentyBooks = statementsToList("/api/books?size=100");

        assertThat(withTwentyBooks).isEqualTo(withTenBooks);
    }

    @Test
    void listingBooksTakesAtMostThreeStatements() {
        addAuthorsWithBooksAndReviews(5);

        // books + authors in one join, reviews for the page in one batch, categories in one batch
        assertThat(statementsToList("/api/books?size=100")).isLessThanOrEqualTo(3);
    }

    @Test
    void aFullPageAddsOnlyTheCountQuery() {
        addAuthorsWithBooksAndReviews(5);

        assertThat(statementsToList("/api/books")).isLessThanOrEqualTo(4);
    }

    @Test
    void searchDoesNotRunAQueryPerBook() {
        long withTenBooks = statementsToList("/api/books/search");
        addAuthorsWithBooksAndReviews(5);

        assertThat(statementsToList("/api/books/search")).isEqualTo(withTenBooks);
    }

    @Test
    void oneBookTakesAConstantNumberOfStatements() {
        // book + author, its reviews, its categories
        assertThat(statementsToList("/api/books/1")).isLessThanOrEqualTo(3);
    }

}
