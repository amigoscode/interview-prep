package com.amigoscode.interview;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 2: validation on POST /api/books. A rejected book is a 400 whose body names the field
 * (title, isbn or price), and nothing is saved.
 */
class Task2ValidationCheck extends CheckBase {

    private void assertRejected(String json, String field) {
        long before = count("SELECT COUNT(*) FROM books");

        Response response = post("/api/books", json);

        assertThat(response.status()).as(response.body()).isEqualTo(400);
        assertThat(response.body().toLowerCase()).as("the error names the field").contains(field.toLowerCase());
        assertThat(count("SELECT COUNT(*) FROM books")).as("nothing saved").isEqualTo(before);
    }

    @Test
    void aValidBookIsCreated() {
        Response response = post("/api/books", bookJson("Carrie", "978-0307743664", "Horror", "8.99", 1L));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.<String>read("$.title")).isEqualTo("Carrie");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankTitleIsRejected(String title) {
        assertRejected(bookJson(title, "978-0307743664", "Horror", "8.99", 1L), "title");
    }

    @Test
    void missingTitleIsRejected() {
        assertRejected(bookJson(null, "978-0307743664", "Horror", "8.99", 1L), "title");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankIsbnIsRejected(String isbn) {
        assertRejected(bookJson("Carrie", isbn, "Horror", "8.99", 1L), "isbn");
    }

    @Test
    void missingIsbnIsRejected() {
        assertRejected(bookJson("Carrie", null, "Horror", "8.99", 1L), "isbn");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01"})
    void priceThatIsNotGreaterThanZeroIsRejected(String price) {
        assertRejected(bookJson("Carrie", "978-0307743664", "Horror", price, 1L), "price");
    }

    @Test
    void missingPriceIsRejected() {
        assertRejected(bookJson("Carrie", "978-0307743664", "Horror", null, 1L), "price");
    }

    @Test
    void theSmallestPositivePriceIsAccepted() {
        assertThat(post("/api/books", bookJson("Carrie", "978-0307743664", "Horror", "0.01", 1L)).status())
                .isEqualTo(201);
    }

}
