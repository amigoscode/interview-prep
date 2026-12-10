package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task13NPlusOneTest extends ApiTestSupport {

    @Test
    void listingTodosFiresAtMostTwoQueries() {
        long queries = countQueries(() -> assertThat(getJson("/api/todos").status()).isEqualTo(200));

        assertThat(queries).isLessThanOrEqualTo(2);
    }

    @Test
    void theQueryCountDoesNotGrowWithTheNumberOfTodos() {
        for (int i = 0; i < 6; i++) {
            postJson("/api/todos", todoJson("extra " + i, "LOW"));
        }

        long queries = countQueries(() -> getJson("/api/todos"));

        assertThat(queries).isLessThanOrEqualTo(2);
    }

    @Test
    void aFilteredPageAlsoStaysFlat() {
        // a page that is not the last one also needs its count query: 3 at most
        long queries = countQueries(() -> getJson("/api/todos?completed=false&page=0&size=5"));

        assertThat(queries).isLessThanOrEqualTo(3);
    }

    @Test
    void theResponseStillCarriesUsersAndComments() {
        Response response = getJson("/api/todos");

        assertThat(response.items()).hasSize(12).allSatisfy(todo -> assertThat(todo).containsKeys("user", "comments"));
        assertThat((String) response.read("$.content[0].user.username")).isEqualTo("johndoe");
        assertThat((String) response.read("$.content[0].user.email")).isEqualTo("john.doe@example.com");
        assertThat((String) response.read("$.content[0].comments[0].content")).isEqualTo("Don't forget the organic eggs!");
        assertThat((String) response.read("$.content[11].user.username")).isEqualTo("alicewong");
        assertThat((Integer) response.read("$.content[5].comments.length()")).isZero();
    }

    @Test
    void overdueAndUpcomingStayFlatToo() {
        assertThat(countQueries(() -> getJson("/api/todos/overdue"))).isLessThanOrEqualTo(2);
        assertThat(countQueries(() -> getJson("/api/todos/upcoming?days=36500"))).isLessThanOrEqualTo(2);
    }

}
