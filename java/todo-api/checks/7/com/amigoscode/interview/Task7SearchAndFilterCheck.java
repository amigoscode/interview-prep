package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task7SearchAndFilterCheck extends CheckApi {

    @Test
    void completedFalseReturnsOnlyIncompleteTodos() {
        Response response = getJson("/api/todos?completed=false");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactlyInAnyOrder(1, 2, 4, 5, 7, 8, 10, 11, 12);
    }

    @Test
    void completedTrueReturnsOnlyCompletedTodos() {
        assertThat(getJson("/api/todos?completed=true").ids()).containsExactlyInAnyOrder(3, 6, 9);
    }

    @Test
    void priorityHighReturnsOnlyHighPriorityTodos() {
        assertThat(getJson("/api/todos?priority=HIGH").ids()).containsExactlyInAnyOrder(1, 2, 7, 9, 12);
    }

    @Test
    void userIdReturnsThatUsersTodos() {
        assertThat(getJson("/api/todos?userId=3").ids()).containsExactlyInAnyOrder(7, 8, 9);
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
    void searchLooksAtTheTitle() {
        // "eggs" is only in todo 1's description
        assertThat(getJson("/api/todos?search=eggs").ids()).isEmpty();
    }

    @Test
    void filtersCombine() {
        assertThat(getJson("/api/todos?completed=false&priority=HIGH").ids()).containsExactlyInAnyOrder(1, 2, 7, 12);
        assertThat(getJson("/api/todos?completed=false&priority=HIGH&userId=1").ids()).containsExactlyInAnyOrder(1, 2);
        assertThat(getJson("/api/todos?priority=MEDIUM&search=re").ids()).containsExactlyInAnyOrder(4, 6, 11);
        assertThat(getJson("/api/todos?completed=true&priority=HIGH&search=deploy").ids()).containsExactly(9);
    }

    @Test
    void noMatchIsAnEmptyResultNotAnError() {
        Response response = getJson("/api/todos?search=nothing-like-this");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).isEmpty();
    }

    @Test
    void noFilterStillReturnsEveryTodo() {
        assertThat(getJson("/api/todos").ids()).hasSize(12);
    }

}
