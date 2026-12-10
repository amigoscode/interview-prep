package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 7: every error is an ErrorResponse: {"timestamp", "status", "message", "path"}, where status
 * is the HTTP status, path is the request path and message is not blank. No stack traces.
 */
class Task7ErrorHandlingCheck extends CheckBase {

    static void assertErrorResponse(Response response, int status, String path) {
        assertThat(response.status()).as(response.body()).isEqualTo(status);
        Map<String, Object> body = response.read("$");
        assertThat(body).containsKeys("timestamp", "status", "message", "path");
        assertThat(body.get("timestamp")).isNotNull();
        assertThat(((Number) body.get("status")).intValue()).isEqualTo(status);
        assertThat((String) body.get("message")).isNotBlank();
        assertThat(body.get("path")).isEqualTo(path);
        assertNoInternals(response);
    }

    static void assertNoInternals(Response response) {
        assertThat(response.body())
                .doesNotContain("\"trace\"")
                .doesNotContain("Exception")
                .doesNotContain("\tat ")
                .doesNotContain("at com.amigoscode");
    }

    @Test
    void missingBookIs404() {
        assertErrorResponse(get("/api/books/999"), 404, "/api/books/999");
    }

    @Test
    void missingAuthorIs404() {
        assertErrorResponse(get("/api/authors/999"), 404, "/api/authors/999");
    }

    @Test
    void reviewForAMissingBookIs404() {
        assertErrorResponse(post("/api/reviews/book/999", reviewJson("Ann", "Great", 5)), 404, "/api/reviews/book/999");
    }

    @Test
    void validationErrorIs400AndNamesTheField() {
        Response response = post("/api/books", bookJson("", "978-1", "Horror", "5", 1L));

        assertErrorResponse(response, 400, "/api/books");
        assertThat(response.<String>read("$.message").toLowerCase()).contains("title");
    }

    @Test
    void malformedJsonIs400() {
        assertErrorResponse(post("/api/books", "{\"title\": "), 400, "/api/books");
    }

    @Test
    void wrongTypeInThePathIs400() {
        assertErrorResponse(get("/api/books/abc"), 400, "/api/books/abc");
    }

    @Test
    void unknownUrlIs404() {
        assertErrorResponse(get("/api/nope"), 404, "/api/nope");
    }

    @Test
    void wrongMethodIs405() {
        assertErrorResponse(put("/api/reviews/book/1", "{}"), 405, "/api/reviews/book/1");
    }

}
