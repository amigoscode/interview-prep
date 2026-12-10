package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task8PaginationCheck extends CheckApi {

    @Test
    void firstPageOfFive() {
        Response response = getJson("/api/todos?page=0&size=5");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).as("todos in \"content\", in id order").containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void includesPaginationMetadata() {
        Response response = getJson("/api/todos?page=0&size=5");

        assertThat(response.find("totalElements")).as("totalElements").isEqualTo(12);
        assertThat(response.find("totalPages")).as("totalPages").isEqualTo(3);
        assertThat(response.find("number")).as("number (the current page)").isEqualTo(0);
    }

    @Test
    void laterPages() {
        assertThat(getJson("/api/todos?page=1&size=5").ids()).containsExactly(6, 7, 8, 9, 10);

        Response last = getJson("/api/todos?page=2&size=5");
        assertThat(last.ids()).containsExactly(11, 12);
        assertThat(last.find("number")).isEqualTo(2);
        assertThat(last.find("totalElements")).isEqualTo(12);
    }

    @Test
    void noParametersStillReturnsEveryTodo() {
        Response response = getJson("/api/todos");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        assertThat(response.find("totalElements")).isEqualTo(12);
    }

}
