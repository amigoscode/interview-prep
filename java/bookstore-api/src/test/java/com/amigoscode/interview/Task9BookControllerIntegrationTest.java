package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 9: BookController through the real Spring context (no mocks) with MockMvc.
 * Every test starts from the seed data (see {@link ApiTestBase#resetToSeedData}).
 */
@SpringBootTest
@AutoConfigureMockMvc
class Task9BookControllerIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    ObjectProvider<CacheManager> cacheManagers;

    @BeforeEach
    void resetToSeedData() {
        ApiTestBase.resetToSeedData(jdbc, dataSource, cacheManagers);
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    @Test
    void getBooksReturns200AndTheBooks() throws Exception {
        mvc.perform(get("/api/books"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.content", hasSize(10)))
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.content[0].title").value("1984"))
                .andExpect(jsonPath("$.content[0].isbn").value("978-0451524935"))
                .andExpect(jsonPath("$.content[0].genre").value("Dystopian"))
                .andExpect(jsonPath("$.content[0].price").value(9.99))
                .andExpect(jsonPath("$.content[0].publishedDate").value("1949-06-08"))
                .andExpect(jsonPath("$.content[0].author.id").value(1))
                .andExpect(jsonPath("$.content[0].author.name").value("George Orwell"))
                .andExpect(jsonPath("$.content[0].author.books").doesNotExist())
                .andExpect(jsonPath("$.content[0].reviews", hasSize(2)))
                .andExpect(jsonPath("$.content[0].reviews[0].reviewerName", notNullValue()))
                .andExpect(jsonPath("$.content[0].reviews[0].book").doesNotExist())
                .andExpect(jsonPath("$.page.totalElements").value(10));
    }

    @Test
    void postBookReturns201AndTheCreatedBook() throws Exception {
        mvc.perform(post("/api/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ApiTestBase.bookJson("The Shining", "978-0307743657", "Horror", "9.99", 1L)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.title").value("The Shining"))
                .andExpect(jsonPath("$.isbn").value("978-0307743657"))
                .andExpect(jsonPath("$.genre").value("Horror"))
                .andExpect(jsonPath("$.price").value(9.99))
                .andExpect(jsonPath("$.author.id").value(1))
                .andExpect(jsonPath("$.author.name").value("George Orwell"));

        assertThat(count("SELECT COUNT(*) FROM books WHERE title = 'The Shining'")).isEqualTo(1);
    }

    @Test
    void postInvalidBookReturns400() throws Exception {
        mvc.perform(post("/api/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ApiTestBase.bookJson("", "978-0307743657", "Horror", "9.99", 1L)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("title must not be blank"));
    }

    @Test
    void postBookWithAnUnknownAuthorReturns404AndSavesNothing() throws Exception {
        mvc.perform(post("/api/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ApiTestBase.bookJson("Ghost", "978-0", "Horror", "9.99", 999L)))
                .andExpect(status().isNotFound());

        assertThat(count("SELECT COUNT(*) FROM books")).isEqualTo(10);
    }

    @Test
    void deleteBookReturns204AndRemovesIt() throws Exception {
        mvc.perform(delete("/api/books/6"))
                .andExpect(status().isNoContent());

        assertThat(count("SELECT COUNT(*) FROM books WHERE id = 6")).isZero();
        mvc.perform(get("/api/books/6")).andExpect(status().isNotFound());
    }

    @Test
    void deletingABookDeletesItsReviewsAndCategoryLinks() throws Exception {
        mvc.perform(delete("/api/books/1"))
                .andExpect(status().isNoContent());

        assertThat(count("SELECT COUNT(*) FROM reviews WHERE book_id = 1")).isZero();
        assertThat(count("SELECT COUNT(*) FROM book_categories WHERE book_id = 1")).isZero();
        assertThat(count("SELECT COUNT(*) FROM reviews")).isEqualTo(13);
        assertThat(count("SELECT COUNT(*) FROM categories")).isEqualTo(5);
    }

    @Test
    void deleteMissingBookReturns404() throws Exception {
        mvc.perform(delete("/api/books/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

}
