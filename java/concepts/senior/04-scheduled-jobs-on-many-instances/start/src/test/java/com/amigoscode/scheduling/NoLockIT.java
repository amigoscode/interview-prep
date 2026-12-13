package com.amigoscode.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.support.PostgresTest;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task1")
class NoLockIT extends PostgresTest {

    private static final Map<String, String> NAIVE = Map.of("app.reminders.write", "check-then-act");

    @Test
    @DisplayName("No lock: one instance on its own sends exactly one reminder per overdue invoice (the job itself is fine)")
    void oneInstanceSendsOneReminderPerInvoice() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(1, "no-lock", NAIVE);
        cluster.at(MONDAY.atTime(9, 0));

        cluster.overlappingTicks();

        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.duplicates()).isZero();
    }

    @Test
    @DisplayName("No lock: three instances whose runs overlap all run the job, and every customer gets three reminders (this documents the bug)")
    void threeOverlappingInstancesSendEveryReminderThreeTimes() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "no-lock", NAIVE);
        cluster.at(MONDAY.atTime(9, 0));

        assertThat(cluster.overlappingTicks()).containsExactly("instance-1", "instance-2", "instance-3");

        assertThat(REPORT.reminders()).isEqualTo(150);
        assertThat(REPORT.invoicesReminded()).isEqualTo(50);
        assertThat(REPORT.remindersBySender()).as("reminders sent by each instance")
                .isEqualTo(Map.of("instance-1", 50, "instance-2", 50, "instance-3", 50));
    }

    @Test
    @DisplayName("No lock: when the runs do not overlap, the second and third instance find nothing left to send (the bug needs overlap)")
    void runsThatDoNotOverlapFindNothingLeft() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "no-lock", NAIVE);
        cluster.at(MONDAY.atTime(9, 0));

        assertThat(cluster.ticksOneByOne()).containsExactly("instance-1", "instance-2", "instance-3");

        assertThat(cluster.gate().entered("instance-2").join()).as("invoices instance-2 loaded").isZero();
        assertThat(cluster.gate().entered("instance-3").join()).as("invoices instance-3 loaded").isZero();
        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.remindersBySender()).containsOnlyKeys("instance-1");
    }
}
