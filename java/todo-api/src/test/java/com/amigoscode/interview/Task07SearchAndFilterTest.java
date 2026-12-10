package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task07SearchAndFilterTest extends ApiTestSupport {

    @Test
    void completedFalseReturnsOnlyIncompleteTodos() {
        Response response = getJson("/api/todos?completed=false");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactly(1, 2, 4, 5, 7, 8, 10, 11, 12);
        assertThat(response.items()).allSatisfy(todo -> assertThat(todo.get("completed")).isEqualTo(false));
    }

    @Test
    void completedTrueReturnsOnlyCompletedTodos() {
        assertThat(getJson("/api/todos?completed=true").ids()).containsExactly(3, 6, 9);
    }

    @Test
    void priorityHighReturnsOnlyHighPriorityTodos() {
        Response response = getJson("/api/todos?priority=HIGH");

        assertThat(response.ids()).containsExactly(1, 2, 7, 9, 12);
        assertThat(response.items()).allSatisfy(todo -> assertThat(todo.get("priority")).isEqualTo("HIGH"));
    }

    @Test
    void userIdReturnsThatUsersTodos() {
        assertThat(getJson("/api/todos?userId=3").ids()).containsExactly(7, 8, 9);
    }

    @Test
    void searchMatchesPartOfTheTitle() {
        assertThat(getJson("/api/todos?search=groceries").ids()).containsExactly(1);
        assertThat(getJson("/api/todos?search=report").ids()).containsExactly(2);
    }

    @Test
    void searchIgnoresCase() {
        assertThat(getJson("/api/todos?search=GROCERIES").ids()).containsExactly(1);
        assertThat(getJson("/api/todos?search=bUy").ids()).containsExactly(1);
    }

    @Test
    void searchLooksAtTheTitleOnly() {
        // "eggs" is only in todo 1's description
        assertThat(getJson("/api/todos?search=eggs").ids()).isEmpty();
    }

    @Test
    void searchTreatsLikeWildcardsAsText() {
        assertThat(getJson("/api/todos?search=%25").ids()).isEmpty();
        assertThat(getJson("/api/todos?search=_").ids()).isEmpty();
    }

    @Test
    void filtersCombine() {
        assertThat(getJson("/api/todos?completed=false&priority=HIGH").ids()).containsExactly(1, 2, 7, 12);
        assertThat(getJson("/api/todos?completed=false&priority=HIGH&userId=1").ids()).containsExactly(1, 2);
        assertThat(getJson("/api/todos?priority=MEDIUM&search=re").ids()).containsExactly(4, 6, 11);
        assertThat(getJson("/api/todos?completed=true&priority=HIGH&search=deploy").ids()).containsExactly(9);
    }

    @Test
    void noMatchIsAnEmptyResultNotAnError() {
        Response response = getJson("/api/todos?search=nothing-like-this");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).isEmpty();
    }

    @Test
    void anUnknownPriorityIs400() {
        Response response = getJson("/api/todos?priority=BANANA");

        assertThat(response.status()).isEqualTo(400);
        assertThat((String) response.read("$.message")).contains("BANANA").contains("LOW, MEDIUM, HIGH");
    }

    @Test
    void filtersWorkWithPagination() {
        Response response = getJson("/api/todos?completed=false&page=1&size=4");

        assertThat(response.ids()).containsExactly(7, 8, 10, 11);
        assertThat((Integer) response.read("$.page.totalElements")).isEqualTo(9);
        assertThat((Integer) response.read("$.page.totalPages")).isEqualTo(3);
    }

}
