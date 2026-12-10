package com.amigoscode.interview;

import com.amigoscode.interview.book.Book;
import com.amigoscode.interview.book.BookService;
import com.amigoscode.interview.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 1: GET /api/books/{id}. */
class Task1GetBookByIdTest extends ApiTestBase {

    @Autowired
    BookService bookService;

    @Test
    void returns200WithTheBookWhenFound() {
        Response response = get("/api/books/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<Integer>read("$.id")).isEqualTo(1);
        assertThat(response.<String>read("$.title")).isEqualTo("1984");
        assertThat(response.<String>read("$.isbn")).isEqualTo("978-0451524935");
        assertThat(response.<String>read("$.author.name")).isEqualTo("George Orwell");
    }

    @Test
    void returns404WhenTheBookDoesNotExist() {
        assertThat(get("/api/books/999").status()).isEqualTo(404);
    }

    @Test
    void findsABookCreatedThroughTheApi() {
        long id = createBook("The Shining", "Horror", 1L);

        Response response = get("/api/books/" + id);

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<String>read("$.title")).isEqualTo("The Shining");
    }

    @Test
    void serviceReturnsTheBook() {
        Book book = bookService.getBookById(1L);

        assertThat(book.getTitle()).isEqualTo("1984");
    }

    @Test
    void serviceThrowsNotFoundForAMissingBook() {
        assertThatThrownBy(() -> bookService.getBookById(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("999");
    }

}
