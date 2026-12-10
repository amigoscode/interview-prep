package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Due dates are moved relative to today with SQL, so the test does not age. Interpretation (see
 * SOLUTION.md): overdue is dueDate < today; upcoming is today <= dueDate <= today + days.
 */
class Task14DueDatesTest extends ApiTestSupport {

    private final LocalDate today = LocalDate.now();

    @BeforeEach
    void moveDueDates() {
        dueIn(1, 1);      // incomplete, tomorrow
        dueIn(2, 5);      // incomplete, in 5 days
        dueIn(4, 10);     // incomplete, in 10 days
        dueIn(3, 1);      // completed, tomorrow
        dueIn(5, -1);     // incomplete, yesterday
        dueIn(8, 0);      // incomplete, today
        dueIn(10, 3);     // incomplete, in exactly 3 days
        dueIn(11, 7);     // incomplete, in exactly 7 days
        jdbc.update("update todos set due_date = null where id = 12");
        // still in 2024 and incomplete: 7. Completed and in the past: 6, 9.
    }

    @Test
    void overdueIsIncompleteAndDueBeforeToday() {
        Response response = getJson("/api/todos/overdue");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactly(7, 5);  // oldest first
    }

    @Test
    void dueTodayIsNotOverdue() {
        assertThat(getJson("/api/todos/overdue").ids()).doesNotContain(8);
    }

    @Test
    void completedTodosAreNeverOverdue() {
        assertThat(getJson("/api/todos/overdue").ids()).doesNotContain(6, 9);
    }

    @Test
    void upcomingDefaultsToThreeDays() {
        Response response = getJson("/api/todos/upcoming");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.ids()).containsExactly(8, 1, 10);  // today, +1, +3; soonest first
    }

    @Test
    void upcomingWithSevenDays() {
        assertThat(getJson("/api/todos/upcoming?days=7").ids()).containsExactly(8, 1, 10, 2, 11);
    }

    @Test
    void upcomingWithZeroDaysIsDueToday() {
        assertThat(getJson("/api/todos/upcoming?days=0").ids()).containsExactly(8);
    }

    @Test
    void completedTodosAreNeverUpcoming() {
        assertThat(getJson("/api/todos/upcoming?days=7").ids()).doesNotContain(3);
    }

    @Test
    void upcomingNeverIncludesOverdueOrUndatedTodos() {
        assertThat(getJson("/api/todos/upcoming?days=36500").ids()).doesNotContain(5, 7, 12).contains(4);
    }

    @Test
    void negativeDaysIs400() {
        Response response = getJson("/api/todos/upcoming?days=-1");

        assertThat(response.status()).isEqualTo(400);
        assertThat((String) response.read("$.errors.days")).isEqualTo("days must not be negative");
    }

    @Test
    void nonNumericDaysIs400() {
        assertThat(getJson("/api/todos/upcoming?days=soon").status()).isEqualTo(400);
    }

    @Test
    void theNewPathsDoNotClashWithGetById() {
        assertThat(getJson("/api/todos/1").status()).isEqualTo(200);
    }

    private void dueIn(long id, int days) {
        jdbc.update("update todos set due_date = ? where id = ?", today.plusDays(days), id);
    }

}
