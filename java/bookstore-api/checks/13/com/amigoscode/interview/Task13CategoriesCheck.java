package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 13: categories. CRUD on /api/categories, PUT and DELETE on
 * /api/books/{bookId}/categories/{categoryId} to assign and remove, and a book's JSON lists its
 * categories in "categories". Category JSON: {"id", "name", "description"}.
 */
class Task13CategoriesCheck extends CheckBase {

    private static String categoryJson(String name, String description) {
        return "{\"name\": " + quote(name) + ", \"description\": " + quote(description) + "}";
    }

    private long createCategory(String name) {
        Response created = post("/api/categories", categoryJson(name, "Created by a check"));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return ((Number) created.read("$.id")).longValue();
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
    }

    @Test
    void getsOneCategory() {
        Map<String, Object> first = items(get("/api/categories")).getFirst();

        Response response = get("/api/categories/" + first.get("id"));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<String>read("$.name")).isEqualTo(first.get("name"));
    }

    @Test
    void missingCategoryIs404() {
        assertThat(get("/api/categories/999").status()).isEqualTo(404);
    }

    @Test
    void createsACategory() {
        Response created = post("/api/categories", categoryJson("Horror", "Scary books."));

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.<String>read("$.name")).isEqualTo("Horror");
        long id = ((Number) created.read("$.id")).longValue();
        assertThat(get("/api/categories/" + id).<String>read("$.description")).isEqualTo("Scary books.");
        assertThat(items(get("/api/categories"))).hasSize(6);
    }

    @Test
    void updatesACategory() {
        long id = createCategory("Horor");

        Response updated = put("/api/categories/" + id, categoryJson("Horror", "Fixed the typo"));

        assertThat(updated.status()).isEqualTo(200);
        assertThat(get("/api/categories/" + id).<String>read("$.name")).isEqualTo("Horror");
        assertThat(get("/api/categories/" + id).<String>read("$.description")).isEqualTo("Fixed the typo");
    }

    @Test
    void deletesACategory() {
        long id = createCategory("Temporary");

        assertThat(delete("/api/categories/" + id).status()).isEqualTo(204);
        assertThat(get("/api/categories/" + id).status()).isEqualTo(404);
    }

    @Test
    void assignsACategoryToABook() {
        long id = createCategory("Horror");

        Response response = put("/api/books/6/categories/" + id);

        assertThat(response.status()).as(response.body()).isBetween(200, 299);
        assertThat(categoryNamesOf(6)).contains("Horror");
    }

    @Test
    void assigningTwiceKeepsOneLink() {
        long id = createCategory("Horror");

        put("/api/books/6/categories/" + id);
        put("/api/books/6/categories/" + id);

        assertThat(categoryNamesOf(6)).containsOnlyOnce("Horror");
    }

    @Test
    void removesACategoryFromABook() {
        long id = createCategory("Horror");
        put("/api/books/6/categories/" + id);

        Response response = delete("/api/books/6/categories/" + id);

        assertThat(response.status()).as(response.body()).isBetween(200, 299);
        assertThat(categoryNamesOf(6)).doesNotContain("Horror");
        assertThat(get("/api/categories/" + id).status()).as("the category itself stays").isEqualTo(200);
    }

    @Test
    void assigningWithAnUnknownBookOrCategoryIs404() {
        long id = createCategory("Horror");

        assertThat(put("/api/books/999/categories/" + id).status()).isEqualTo(404);
        assertThat(put("/api/books/1/categories/999").status()).isEqualTo(404);
    }

    @Test
    void jsonHasNoLoopBetweenBooksAndCategories() {
        long id = createCategory("Horror");
        put("/api/books/6/categories/" + id);

        Response book = get("/api/books/6");
        Response category = get("/api/categories/" + id);

        assertThat(book.<List<Map<String, Object>>>read("$.categories"))
                .allSatisfy(each -> assertThat(each).doesNotContainKey("books"));
        assertThat(category.body()).doesNotContain("\"books\"");
        assertThat(items(get("/api/categories"))).allSatisfy(each -> assertThat(each).doesNotContainKey("books"));
    }

}
