package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task08PaginationTest extends ApiTestSupport {

    @Test
    void firstPageOfFive() {
        Response response = getJson("/api/todos?page=0&size=5");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void includesPaginationMetadata() {
        Response response = getJson("/api/todos?page=0&size=5");

        assertThat((Integer) response.read("$.page.totalElements")).isEqualTo(12);
        assertThat((Integer) response.read("$.page.totalPages")).isEqualTo(3);
        assertThat((Integer) response.read("$.page.number")).isZero();
        assertThat((Integer) response.read("$.page.size")).isEqualTo(5);
    }

    @Test
    void laterPages() {
        assertThat(getJson("/api/todos?page=1&size=5").ids()).containsExactly(6, 7, 8, 9, 10);

        Response last = getJson("/api/todos?page=2&size=5");
        assertThat(last.ids()).containsExactly(11, 12);
        assertThat((Integer) last.read("$.page.number")).isEqualTo(2);
    }

    @Test
    void aPagePastTheEndIsEmpty() {
        Response response = getJson("/api/todos?page=9&size=5");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).isEmpty();
        assertThat((Integer) response.read("$.page.totalElements")).isEqualTo(12);
    }

    @Test
    void noParametersStillReturnsEveryTodo() {
        Response response = getJson("/api/todos");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        assertThat((Integer) response.read("$.page.size")).isEqualTo(20);
        assertThat((Integer) response.read("$.page.totalElements")).isEqualTo(12);
    }

    @Test
    void sizeAloneUsesPageZero() {
        assertThat(getJson("/api/todos?size=3").ids()).containsExactly(1, 2, 3);
    }

    @Test
    void sortIsSupported() {
        assertThat(getJson("/api/todos?size=3&sort=id,desc").ids()).containsExactly(12, 11, 10);
    }

    @Test
    void anOversizedPageIsCappedNotAnError() {
        Response response = getJson("/api/todos?size=100000");

        assertThat(response.status()).isEqualTo(200);
        assertThat((Integer) response.read("$.page.size")).isEqualTo(100);
    }

}
