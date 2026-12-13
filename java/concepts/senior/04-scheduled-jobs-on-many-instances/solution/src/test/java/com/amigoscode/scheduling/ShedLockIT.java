package com.amigoscode.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.deploy.Report.ShedLockRow;
import com.amigoscode.scheduling.support.PostgresTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task2")
class ShedLockIT extends PostgresTest {

    private static final String LOCK = "invoice-reminders";

    @Test
    @DisplayName("ShedLock: three overlapping ticks, one instance runs the job, the other two skip it, 50 reminders")
    void onlyOneInstanceRunsTheJob() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "shedlock", Map.of());
        cluster.at(MONDAY.atTime(9, 0));

        assertThat(cluster.overlappingTicks()).as("instances that got into the job").containsExactly("instance-1");

        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.duplicates()).isZero();
        assertThat(REPORT.remindersBySender()).containsOnlyKeys("instance-1");
    }

    @Test
    @DisplayName("ShedLock: while the job runs, the shedlock row names the instance that holds it, until locked_at + lockAtMostFor (50 minutes)")
    void theLockRowSaysWhoHoldsItAndUntilWhen() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(2, "shedlock", Map.of());
        cluster.at(MONDAY.atTime(9, 0));

        CompletableFuture<Void> run = cluster.startHeld(cluster.instance(1));
        assertThat(REPORT.shedLock(LOCK)).as("the shedlock row for " + LOCK)
                .contains(new ShedLockRow(LOCK, "instance-1",
                        Cluster.london(MONDAY.atTime(9, 0)), Cluster.london(MONDAY.atTime(9, 50))));
        cluster.release(List.of(run));
    }

    @Test
    @DisplayName("ShedLock: a tick 2 seconds late, after the run has finished, still skips: lockAtLeastFor keeps the lock until locked_at + 5 minutes")
    void aLateTickAfterTheRunStillSkips() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(2, "shedlock", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        Cluster.join(cluster.instance(1).tick());
        assertThat(cluster.entered()).containsExactly("instance-1");

        cluster.clock().advance(Duration.ofSeconds(2));
        cluster.gate().clear();
        Cluster.join(cluster.instance(2).tick());

        assertThat(cluster.gate().hasEntered("instance-2")).as("instance-2 got into the job").isFalse();
        assertThat(REPORT.shedLock(LOCK).map(ShedLockRow::lockUntil))
                .as("lock_until after the run").contains(Cluster.london(MONDAY.atTime(9, 5)));
    }

    @Test
    @DisplayName("ShedLock: at the next hour's tick the lock is free again, and whichever instance ticks first takes it and runs")
    void theNextHourTheLockIsFreeAgain() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(2, "shedlock", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        Cluster.join(cluster.instance(1).tick());

        cluster.at(MONDAY.atTime(10, 0));
        cluster.gate().clear();
        Cluster.join(cluster.instance(2).tick());
        Cluster.join(cluster.instance(1).tick());

        assertThat(cluster.entered()).as("instances that got into the job at 10:00").containsExactly("instance-2");
        assertThat(REPORT.shedLock(LOCK).map(ShedLockRow::lockedBy)).contains("instance-2");
        assertThat(REPORT.shedLock(LOCK).map(ShedLockRow::lockedAt)).contains(Cluster.london(MONDAY.atTime(10, 0)));
    }
}
