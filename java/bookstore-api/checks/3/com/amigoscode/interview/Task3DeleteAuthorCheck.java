package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 3: deleting an author who has books. Either answer from the task passes: refuse with 409 or
 * 400 and a message that mentions the books, or delete/reassign the books and return 2xx. Never 5xx.
 */
class Task3DeleteAuthorCheck extends CheckBase {

    @Test
    void deletingAnAuthorWithBooksIsNotAServerError() {
        Response response = delete("/api/authors/1");

        assertThat(response.status()).as(response.body()).isIn(200, 204, 400, 409);
    }

    @Test
    void aRefusedDeleteExplainsItselfAndKeepsEverything() {
        Response response = delete("/api/authors/1");

        if (response.status() == 400 || response.status() == 409) {
            assertThat(response.body().toLowerCase()).as("the message mentions the books").contains("book");
            assertThat(count("SELECT COUNT(*) FROM authors WHERE id = 1")).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM books WHERE author_id = 1")).isEqualTo(2);
        } else {
            assertThat(response.status()).as(response.body()).isIn(200, 204);
            assertThat(count("SELECT COUNT(*) FROM authors WHERE id = 1")).as("author deleted").isZero();
        }
    }

    @Test
    void anAuthorWithoutBooksIsDeleted() {
        long author = insertAuthor(unique("No-book author"));

        assertThat(delete("/api/authors/" + author).status()).isEqualTo(204);
        assertThat(count("SELECT COUNT(*) FROM authors WHERE id = ?", author)).isZero();
    }

    @Test
    void onceTheBooksAreGoneTheAuthorCanBeDeleted() {
        long author = insertAuthor(unique("Author"));
        long book = createBook(unique("Book"), "Horror", author);
        assertThat(delete("/api/books/" + book).status()).isEqualTo(204);

        assertThat(delete("/api/authors/" + author).status()).isEqualTo(204);
        assertThat(count("SELECT COUNT(*) FROM authors WHERE id = ?", author)).isZero();
    }

}
