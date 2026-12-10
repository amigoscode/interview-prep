package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The seed due dates are all in 2024, so some are moved relative to today first. No date sits on a
 * boundary (today, or exactly today + days): those are yours to decide.
 */
class Task14DueDatesCheck extends CheckApi {

    @BeforeEach
    void moveDueDates() {
        dueIn(1, 1);      // incomplete, tomorrow
        dueIn(2, 5);      // incomplete, in 5 days
        dueIn(4, 10);     // incomplete, in 10 days
        dueIn(3, 1);      // completed, tomorrow
        dueIn(5, -1);     // incomplete, yesterday
        jdbc.update("update todos set due_date = null where id = 12");
        // Still in 2024: incomplete 7, 8, 10, 11; completed 6, 9.
    }

    @Test
    void overdueIsIncompleteAndDueBeforeToday() {
        Response response = getJson("/api/todos/overdue");

        assertThat(response.status()).as("GET /api/todos/overdue").isEqualTo(200);
        assertThat(response.ids()).containsExactlyInAnyOrder(5, 7, 8, 10, 11);
    }

    @Test
    void upcomingDefaultsToThreeDays() {
        Response response = getJson("/api/todos/upcoming");

        assertThat(response.status()).as("GET /api/todos/upcoming").isEqualTo(200);
        assertThat(response.ids()).as("due tomorrow: 1; completed 3 left out; 2 is 5 days away").containsExactly(1);
    }

    @Test
    void upcomingWithSevenDays() {
        assertThat(getJson("/api/todos/upcoming?days=7").ids()).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void upcomingNeverIncludesCompletedOverdueOrUndatedTodos() {
        assertThat(getJson("/api/todos/upcoming?days=30").ids()).containsExactlyInAnyOrder(1, 2, 4);
    }

    private void dueIn(long id, int days) {
        jdbc.update("update todos set due_date = ? where id = ?", LocalDate.now().plusDays(days), id);
    }

}
