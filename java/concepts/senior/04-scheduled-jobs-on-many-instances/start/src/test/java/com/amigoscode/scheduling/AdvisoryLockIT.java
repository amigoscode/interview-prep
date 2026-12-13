package com.amigoscode.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.deploy.Instance;
import com.amigoscode.scheduling.deploy.Report.AdvisoryLock;
import com.amigoscode.scheduling.support.PostgresTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task3")
class AdvisoryLockIT extends PostgresTest {

    @Test
    @DisplayName("Session-level advisory lock: while the job runs, the lock is held by an idle connection in the pool, not by the job (this documents the pitfall)")
    void aSessionLockSitsOnAnIdleConnection() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(2, "advisory-session", Map.of());
        cluster.at(MONDAY.atTime(9, 0));

        CompletableFuture<Void> run = cluster.startHeld(cluster.instance(1));
        List<AdvisoryLock> locks = REPORT.advisoryLocks();
        cluster.release(List.of(run));

        assertThat(locks).as("advisory locks in pg_locks while instance-1 runs the job").hasSize(1);
        assertThat(locks.getFirst().holder()).isEqualTo("instance-1");
        assertThat(locks.getFirst().granted()).isTrue();
        assertThat(locks.getFirst().sessionState()).as("state of the session holding the lock").isEqualTo("idle");
    }

    @Test
    @DisplayName("Session-level advisory lock: when the pool retires that idle connection, the lock is gone and the next tick runs the job on a second instance (this documents the pitfall)")
    void aSessionLockGoesWithTheConnection() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(2, "advisory-session", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        List<CompletableFuture<Void>> runs = new ArrayList<>();
        runs.add(cluster.startHeld(cluster.instance(1)));

        retireIdleConnections(cluster.instance(1));
        List<AdvisoryLock> locksAfterRetiring = REPORT.advisoryLocks();
        cluster.at(MONDAY.atTime(10, 0));
        runs.add(cluster.tickWhileHeld(cluster.instance(2)));
        cluster.release(runs);

        assertThat(locksAfterRetiring).as("advisory locks after instance-1's pool retired its idle connections").isEmpty();
        assertThat(cluster.entered()).as("instances that got into the job").containsExactly("instance-1", "instance-2");
        assertThat(cluster.gate().lockReleased("instance-1")).as("what pg_advisory_unlock returned to instance-1").isFalse();
    }

    @Test
    @DisplayName("Advisory lock: three overlapping ticks, one instance runs the job, the other two skip it, 50 reminders")
    void onlyOneInstanceRunsTheJob() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "advisory", Map.of());
        cluster.at(MONDAY.atTime(9, 0));

        assertThat(cluster.overlappingTicks()).as("instances that got into the job").containsExactly("instance-1");

        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.remindersBySender()).containsOnlyKeys("instance-1");
    }

    @Test
    @DisplayName("Advisory lock: while the job runs, the lock is held by a connection that is inside a transaction, so the pool cannot touch it")
    void theLockIsHeldByAConnectionInsideATransaction() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(2, "advisory", Map.of());
        cluster.at(MONDAY.atTime(9, 0));

        CompletableFuture<Void> run = cluster.startHeld(cluster.instance(1));
        List<AdvisoryLock> locks = REPORT.advisoryLocks();
        cluster.release(List.of(run));

        assertThat(locks).as("advisory locks in pg_locks while instance-1 runs the job").hasSize(1);
        assertThat(locks.getFirst().holder()).isEqualTo("instance-1");
        assertThat(locks.getFirst().sessionState()).as("state of the session holding the lock").isEqualTo("idle in transaction");
        assertThat(REPORT.advisoryLocks()).as("advisory locks once the run is over").isEmpty();
    }

    @Test
    @DisplayName("Advisory lock: the pool retiring its idle connections mid-run does not release the lock, and the next tick on another instance still skips")
    void retiringIdleConnectionsDoesNotReleaseTheLock() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(2, "advisory", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        List<CompletableFuture<Void>> runs = new ArrayList<>();
        runs.add(cluster.startHeld(cluster.instance(1)));

        retireIdleConnections(cluster.instance(1));
        List<AdvisoryLock> locksAfterRetiring = REPORT.advisoryLocks();
        cluster.at(MONDAY.atTime(10, 0));
        runs.add(cluster.tickWhileHeld(cluster.instance(2)));
        cluster.release(runs);

        assertThat(locksAfterRetiring).as("advisory locks after instance-1's pool retired its idle connections")
                .extracting(AdvisoryLock::holder).containsExactly("instance-1");
        assertThat(cluster.entered()).as("instances that got into the job").containsExactly("instance-1");
        assertThat(REPORT.reminders()).isEqualTo(50);
    }

    /** Like HikariCP's maxLifetime: every idle connection is closed. Returns once they are really gone. */
    private static void retireIdleConnections(Instance instance) {
        List<Integer> idle = REPORT.idleConnections(instance.name());
        instance.retireIdleConnections();
        REPORT.awaitGone(idle);
    }
}
