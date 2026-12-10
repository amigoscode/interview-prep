package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 13: Category CRUD and the many-to-many with Book. */
class Task13CategoriesTest extends ApiTestBase {

    private static String categoryJson(String name, String description) {
        return "{\"name\": " + quote(name) + ", \"description\": " + quote(description) + "}";
    }

    private List<String> categoryNamesOf(long bookId) {
        Response book = get("/api/books/" + bookId);
        assertThat(book.status()).isEqualTo(200);
        return book.read("$.categories[*].name");
    }

    @Test
    void fiveCategoriesAreSeeded() {
        Response response = get("/api/categories");

        assertThat(response.status()).isEqualTo(200);
        List<Map<String, Object>> categories = items(response);
        assertThat(categories).hasSize(5);
        assertThat(categories).allSatisfy(category -> assertThat(category).containsKeys("id", "name", "description"));
        assertThat(categories).extracting(category -> category.get("name")).containsExactly(
                "Award Winners", "Classics", "Political", "Series", "Young Readers");
    }

    @Test
    void getsOneCategory() {
        Response response = get("/api/categories/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<String>read("$.name")).isEqualTo("Classics");
        assertThat(response.<String>read("$.description")).isNotBlank();
    }

    @Test
    void missingCategoryIs404() {
        assertThat(get("/api/categories/999").status()).isEqualTo(404);
    }

    @Test
    void createsACategory() {
        Response created = post("/api/categories", categoryJson("Horror", "Scary books."));

        assertThat(created.status()).isEqualTo(201);
        int id = created.read("$.id");
        assertThat(id).isEqualTo(6);
        assertThat(created.<String>read("$.name")).isEqualTo("Horror");
        assertThat(get("/api/categories/" + id).<String>read("$.description")).isEqualTo("Scary books.");
        assertThat(items(get("/api/categories"))).hasSize(6);
    }

    @Test
    void aCategoryNeedsAName() {
        assertThat(post("/api/categories", categoryJson("  ", "x")).status()).isEqualTo(400);
        assertThat(post("/api/categories", categoryJson(null, "x")).status()).isEqualTo(400);
    }

    @Test
    void categoryNamesAreUnique() {
        Response response = post("/api/categories", categoryJson("classics", "Duplicate"));

        assertThat(response.status()).isEqualTo(409);
        assertThat(items(get("/api/categories"))).hasSize(5);
    }

    @Test
    void updatesACategory() {
        Response updated = put("/api/categories/2", categoryJson("Prize Winners", "Renamed"));

        assertThat(updated.status()).isEqualTo(200);
        assertThat(get("/api/categories/2").<String>read("$.name")).isEqualTo("Prize Winners");
        assertThat(get("/api/categories/2").<String>read("$.description")).isEqualTo("Renamed");
    }

    @Test
    void updateKeepsItsOwnNameButRefusesAnother() {
        assertThat(put("/api/categories/2", categoryJson("Award Winners", "Same name")).status()).isEqualTo(200);
        assertThat(put("/api/categories/2", categoryJson("Classics", "Taken")).status()).isEqualTo(409);
    }

    @Test
    void updatingAMissingCategoryIs404() {
        assertThat(put("/api/categories/999", categoryJson("x", "y")).status()).isEqualTo(404);
    }

    @Test
    void deletesACategory() {
        long id = ((Number) post("/api/categories", categoryJson("Temporary", "x")).read("$.id")).longValue();

        assertThat(delete("/api/categories/" + id).status()).isEqualTo(204);
        assertThat(get("/api/categories/" + id).status()).isEqualTo(404);
    }

    @Test
    void deletingACategoryTakesItOffItsBooksAndKeepsTheBooks() {
        assertThat(categoryNamesOf(1)).contains("Classics");

        assertThat(delete("/api/categories/1").status()).isEqualTo(204);

        assertThat(categoryNamesOf(1)).containsExactly("Political");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM books", Long.class)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM book_categories WHERE category_id = 1", Long.class)).isZero();
    }

    @Test
    void deletingAMissingCategoryIs404() {
        assertThat(delete("/api/categories/999").status()).isEqualTo(404);
    }

    @Test
    void booksShowTheirCategoriesSortedByName() {
        assertThat(categoryNamesOf(1)).containsExactly("Classics", "Political");
        assertThat(categoryNamesOf(6)).isEmpty();
    }

    @Test
    void assignsACategoryToABook() {
        Response response = put("/api/books/6/categories/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<List<String>>read("$.categories[*].name")).containsExactly("Classics");
        assertThat(categoryNamesOf(6)).containsExactly("Classics");
    }

    @Test
    void assigningTwiceKeepsOneLink() {
        put("/api/books/6/categories/1");
        put("/api/books/6/categories/1");

        assertThat(categoryNamesOf(6)).containsExactly("Classics");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM book_categories WHERE book_id = 6", Long.class)).isEqualTo(1);
    }

    @Test
    void removesACategoryFromABook() {
        Response response = delete("/api/books/1/categories/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(categoryNamesOf(1)).containsExactly("Political");
        assertThat(get("/api/categories/1").status()).isEqualTo(200);
    }

    @Test
    void removingACategoryTheBookDoesNotHaveChangesNothing() {
        assertThat(delete("/api/books/6/categories/1").status()).isEqualTo(200);
        assertThat(categoryNamesOf(6)).isEmpty();
    }

    @Test
    void assigningWithAnUnknownBookOrCategoryIs404() {
        assertThat(put("/api/books/999/categories/1").status()).isEqualTo(404);
        assertThat(put("/api/books/1/categories/999").status()).isEqualTo(404);
        assertThat(delete("/api/books/999/categories/1").status()).isEqualTo(404);
        assertThat(delete("/api/books/1/categories/999").status()).isEqualTo(404);
    }

    @Test
    void jsonHasNoLoopBetweenBooksAndCategories() {
        Response book = get("/api/books/1");
        Response categories = get("/api/categories");

        assertThat(book.<List<Map<String, Object>>>read("$.categories"))
                .allSatisfy(category -> assertThat(category).doesNotContainKey("books"));
        assertThat(items(categories)).allSatisfy(category -> assertThat(category).doesNotContainKey("books"));
    }

    @Test
    void aNewBookStartsWithoutCategoriesEvenIfTheRequestSendsSome() {
        Response created = post("/api/books",
                "{\"title\": \"T\", \"isbn\": \"I\", \"price\": 1, \"categories\": [{\"id\": 1}]}");

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.<List<?>>read("$.categories")).isEmpty();
    }

}
