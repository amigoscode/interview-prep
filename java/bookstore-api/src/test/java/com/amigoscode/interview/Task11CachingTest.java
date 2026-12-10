package com.amigoscode.interview;

import com.amigoscode.interview.book.BookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 11: cached reads, and every write that changes what a cached book shows evicts it. */
class Task11CachingTest extends ApiTestBase {

    @Autowired
    CacheManager cacheManager;

    @Autowired
    BookService bookService;

    private long statementsFor(String path) {
        return statementsDuring(() -> assertThat(get(path).status()).isEqualTo(200));
    }

    @Test
    void cachingIsEnabledWithTheTwoCaches() {
        get("/api/books/1");
        get("/api/books");

        assertThat(cacheManager.getCacheNames()).contains("book", "books");
        assertThat(cacheManager.getCache("book").get(1L)).isNotNull();
    }

    @Test
    void theSecondReadOfABookRunsNoSql() {
        assertThat(statementsFor("/api/books/1")).isPositive();

        assertThat(statementsFor("/api/books/1")).isZero();
    }

    @Test
    void theSecondReadOfTheListRunsNoSql() {
        assertThat(statementsFor("/api/books")).isPositive();

        assertThat(statementsFor("/api/books")).isZero();
    }

    @Test
    void aCachedBookIsServedCorrectlyTheSecondTime() {
        String first = get("/api/books/1").body();

        assertThat(get("/api/books/1").body()).isEqualTo(first);
    }

    @Test
    void aBookCachedOutsideARequestIsComplete() {
        // Cached here, with no web request and no open session around it. The cached entity must
        // already hold its reviews and categories, or serializing it later fails (lazy loading).
        bookService.getBookById(1L);
        bookService.getAllBooks(PageRequest.of(0, 10, Sort.by("id")));

        Response one = get("/api/books/1");
        Response list = get("/api/books");

        assertThat(one.status()).isEqualTo(200);
        assertThat(one.<List<?>>read("$.reviews")).hasSize(2);
        assertThat(one.<List<?>>read("$.categories")).hasSize(2);
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.<List<?>>read("$.content[0].reviews")).hasSize(2);
    }

    @Test
    void eachPageSizeAndSortIsCachedSeparately() {
        assertThat(ids(get("/api/books?page=0&size=2&sort=id"))).containsExactly(1, 2);
        assertThat(ids(get("/api/books?page=1&size=2&sort=id"))).containsExactly(3, 4);
        assertThat(ids(get("/api/books?page=0&size=3&sort=id"))).containsExactly(1, 2, 3);
        assertThat(ids(get("/api/books?page=0&size=2&sort=id,desc"))).containsExactly(10, 9);
    }

    @Test
    void aCreatedBookAppearsInTheCachedList() {
        get("/api/books?size=100");

        long id = createBook("Fresh", "Horror", 1L);

        assertThat(ids(get("/api/books?size=100"))).contains((int) id);
    }

    @Test
    void anUpdatedBookIsNotServedStale() {
        get("/api/books/1");
        get("/api/books?size=100");

        Response updated = put("/api/books/1", bookJson("Nineteen Eighty-Four", "978-0451524935", "Dystopian", "10.99", 1L));

        assertThat(updated.status()).isEqualTo(200);
        assertThat(get("/api/books/1").<String>read("$.title")).isEqualTo("Nineteen Eighty-Four");
        assertThat(titles(get("/api/books?size=100"))).contains("Nineteen Eighty-Four").doesNotContain("1984");
    }

    @Test
    void aDeletedBookIsNotServedFromTheCache() {
        long id = createBook("Short-lived", "Horror", 1L);
        get("/api/books/" + id);
        get("/api/books?size=100");

        assertThat(delete("/api/books/" + id).status()).isEqualTo(204);

        assertThat(get("/api/books/" + id).status()).isEqualTo(404);
        assertThat(ids(get("/api/books?size=100"))).doesNotContain((int) id);
    }

    @Test
    void aNewReviewShowsOnTheCachedBook() {
        assertThat(get("/api/books/1").<List<?>>read("$.reviews")).hasSize(2);
        get("/api/books?size=100");

        createReview(1, 3);

        assertThat(get("/api/books/1").<List<?>>read("$.reviews")).hasSize(3);
        assertThat(get("/api/books?size=100").<List<?>>read("$.content[0].reviews")).hasSize(3);
    }

    @Test
    void renamingTheAuthorShowsOnTheCachedBook() {
        get("/api/books/1");
        get("/api/books?size=100");

        assertThat(put("/api/authors/1", "{\"name\": \"Eric Blair\", \"bio\": \"Real name\"}").status()).isEqualTo(200);

        assertThat(get("/api/books/1").<String>read("$.author.name")).isEqualTo("Eric Blair");
        assertThat(get("/api/books?size=100").<String>read("$.content[0].author.name")).isEqualTo("Eric Blair");
    }

    @Test
    void assigningACategoryShowsOnTheCachedBook() {
        get("/api/books/6");

        put("/api/books/6/categories/2");

        assertThat(get("/api/books/6").<List<String>>read("$.categories[*].name")).containsExactly("Award Winners");
    }

    @Test
    void renamingACategoryShowsOnTheCachedBook() {
        get("/api/books/1");

        put("/api/categories/1", "{\"name\": \"Timeless\", \"description\": \"Renamed\"}");

        assertThat(get("/api/books/1").<List<String>>read("$.categories[*].name")).contains("Timeless");
    }

    @Test
    void updatingAMissingBookIs404() {
        assertThat(put("/api/books/999", bookJson("x", "y", "z", "1", 1L)).status()).isEqualTo(404);
    }

    @Test
    void updateIsValidated() {
        assertThat(put("/api/books/1", bookJson("", "y", "z", "1", 1L)).status()).isEqualTo(400);
        assertThat(get("/api/books/1").<String>read("$.title")).isEqualTo("1984");
    }

}
