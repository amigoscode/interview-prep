package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 9: what your integration tests should prove about BookController, checked from outside.
 * (Your own tests for this task use @SpringBootTest and MockMvc; these use real HTTP.)
 */
class Task9BookControllerCheck extends CheckBase {

    @Test
    void getBooksReturns200AndTheBooks() {
        Response response = get("/api/books");

        assertThat(response.status()).isEqualTo(200);
        List<Map<String, Object>> books = items(response);
        assertThat(books).isNotEmpty();
        assertThat(books).allSatisfy(book ->
                assertThat(book).containsKeys("id", "title", "isbn", "genre", "price", "author"));
        Map<String, Object> first = books.stream().filter(book -> Integer.valueOf(1).equals(book.get("id")))
                .findFirst().orElseThrow();
        assertThat(first.get("title")).isEqualTo("1984");
        assertThat(((Map<?, ?>) first.get("author")).get("id")).isEqualTo(1);
    }

    @Test
    void postBookReturns201AndTheCreatedBook() {
        Response response = post("/api/books", bookJson("The Shining", "978-0307743657", "Horror", "9.99", 1L));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.<Integer>read("$.id")).isNotNull();
        assertThat(response.<String>read("$.title")).isEqualTo("The Shining");
        assertThat(response.<String>read("$.isbn")).isEqualTo("978-0307743657");
        assertThat(response.<String>read("$.genre")).isEqualTo("Horror");
        assertThat(response.<Double>read("$.price")).isEqualTo(9.99);
        assertThat(response.<Integer>read("$.author.id")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM books WHERE title = 'The Shining'")).isEqualTo(1);
    }

    @Test
    void deleteBookReturns204AndRemovesIt() {
        long id = createBook("Short-lived", "Horror", 1L);

        assertThat(delete("/api/books/" + id).status()).isEqualTo(204);
        assertThat(count("SELECT COUNT(*) FROM books WHERE id = ?", id)).isZero();
    }

}
