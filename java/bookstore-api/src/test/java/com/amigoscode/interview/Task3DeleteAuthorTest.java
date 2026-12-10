package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 3: deleting an author who still has books. Interpretation: refuse with 409. */
class Task3DeleteAuthorTest extends ApiTestBase {

    private long booksOf(long authorId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM books WHERE author_id = ?", Long.class, authorId);
    }

    @Test
    void deletingAnAuthorWithBooksReturns409WithAClearMessage() {
        Response response = delete("/api/authors/1");

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.<Integer>read("$.status")).isEqualTo(409);
        assertThat(response.<String>read("$.message"))
                .isEqualTo("Cannot delete author 1: they still have 2 book(s). Delete or reassign the books first.");
        assertThat(response.<String>read("$.path")).isEqualTo("/api/authors/1");
    }

    @Test
    void aRefusedDeleteKeepsTheAuthorAndTheBooks() {
        delete("/api/authors/1");

        assertThat(get("/api/authors/1").status()).isEqualTo(200);
        assertThat(booksOf(1)).isEqualTo(2);
    }

    @Test
    void anAuthorWithOneBookIsAlsoRefused() {
        long author = createAuthor(unique("One-book author"));
        createBook(unique("Only book"), "Horror", author);

        Response response = delete("/api/authors/" + author);

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.body()).contains("1 book(s)");
    }

    @Test
    void anAuthorWithoutBooksIsDeleted() {
        long author = createAuthor(unique("No-book author"));

        assertThat(delete("/api/authors/" + author).status()).isEqualTo(204);
        assertThat(get("/api/authors/" + author).status()).isEqualTo(404);
    }

    @Test
    void onceTheBooksAreGoneTheAuthorCanBeDeleted() {
        long author = createAuthor(unique("Author"));
        long book = createBook(unique("Book"), "Horror", author);
        assertThat(delete("/api/authors/" + author).status()).isEqualTo(409);

        assertThat(delete("/api/books/" + book).status()).isEqualTo(204);

        assertThat(delete("/api/authors/" + author).status()).isEqualTo(204);
    }

    @Test
    void deletingAMissingAuthorReturns404() {
        assertThat(delete("/api/authors/999").status()).isEqualTo(404);
    }

}
