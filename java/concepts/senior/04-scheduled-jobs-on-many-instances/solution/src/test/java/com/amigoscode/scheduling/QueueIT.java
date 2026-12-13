package com.amigoscode.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.deploy.Rounds;
import com.amigoscode.scheduling.queue.ClaimedTask;
import com.amigoscode.scheduling.queue.QueueListener;
import com.amigoscode.scheduling.queue.ReminderQueue;
import com.amigoscode.scheduling.support.PostgresTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task5")
class QueueIT extends PostgresTest {

    @Test
    @DisplayName("Queue: three instances drain 50 tasks together: every task done once, 50 reminders, no duplicates, and the work is split 17/17/16")
    void threeInstancesShareTheWork() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "queue", Map.of("app.queue.batch-size", "1"), new Rounds(3));
        cluster.at(MONDAY.atTime(9, 0));

        cluster.ticksAtOnce();

        assertThat(REPORT.duplicates()).as("reminders sent twice").isZero();
        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.count("select count(*) from reminder_task where state = 'DONE'")).isEqualTo(50);
        assertThat(REPORT.remindersBySender().values()).as("reminders sent by each instance")
                .containsExactlyInAnyOrder(17, 17, 16);
    }

    @Test
    @DisplayName("Queue: while one worker's claim transaction is still open, another worker claims different tasks instead of the same ones or waiting")
    void aSecondWorkerSkipsTheRowsTheFirstHasLocked() throws Exception {
        overdueInvoices(20, SUNDAY);
        HoldInstanceOne hold = new HoldInstanceOne();
        Cluster cluster = start(2, "queue", Map.of(), hold);
        cluster.at(MONDAY.atTime(9, 0));
        ReminderQueue first = cluster.instance(1).context().getBean(ReminderQueue.class);
        ReminderQueue second = cluster.instance(2).context().getBean(ReminderQueue.class);
        first.enqueueOverdue(MONDAY);

        CompletableFuture<List<ClaimedTask>> firstClaim = CompletableFuture.supplyAsync(() -> first.claim(5));
        assertThat(hold.selected.await(30, TimeUnit.SECONDS)).as("instance-1 ran its SELECT").isTrue();
        CompletableFuture<List<ClaimedTask>> secondClaim = CompletableFuture.supplyAsync(() -> second.claim(5));
        try {
            await("instance-2's claim, while instance-1's claim transaction is open")
                    .atMost(Duration.ofSeconds(10))
                    .until(secondClaim::isDone);
        } finally {
            hold.release.countDown();
        }

        List<Long> firstIds = firstClaim.get(30, TimeUnit.SECONDS).stream().map(ClaimedTask::id).toList();
        List<Long> secondIds = secondClaim.get(30, TimeUnit.SECONDS).stream().map(ClaimedTask::id).toList();
        assertThat(secondIds).as("tasks instance-2 claimed").hasSize(5).doesNotContainAnyElementsOf(firstIds);
        assertThat(firstIds).as("tasks instance-1 claimed").hasSize(5);
    }

    @Test
    @DisplayName("Queue: a crashed worker's tasks stay claimed while its lease runs, and the others leave them alone")
    void aCrashedWorkersTasksWaitForTheLease() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(2, "queue", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        crash(cluster);

        cluster.clock().advance(Duration.ofMinutes(4));
        Cluster.join(cluster.instance(1).tick());

        assertThat(REPORT.count("select count(*) from reminder_task where state = 'CLAIMED' and claimed_by = 'instance-2'"))
                .as("tasks still claimed by the crashed instance-2").isEqualTo(5);
        assertThat(REPORT.reminders()).isEqualTo(45);
    }

    @Test
    @DisplayName("Queue: once the lease (5 minutes) has run out, a crashed worker's tasks are claimed again and done exactly once")
    void aCrashedWorkersTasksAreClaimedAgainAfterTheLease() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(2, "queue", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        crash(cluster);
        Cluster.join(cluster.instance(1).tick());

        cluster.clock().advance(Duration.ofMinutes(6));
        Cluster.join(cluster.instance(1).tick());

        assertThat(REPORT.count("select count(*) from reminder_task where state = 'DONE'")).isEqualTo(50);
        assertThat(REPORT.count("select count(*) from reminder_task where attempts = 2")).as("tasks claimed twice").isEqualTo(5);
        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.duplicates()).isZero();
    }

    @Test
    @DisplayName("Queue: a worker whose lease ran out, and whose task was claimed again, cannot complete it: 0 rows, no second reminder")
    void aWorkerThatLostItsLeaseCannotCompleteTheTask() throws Exception {
        overdueInvoices(1, SUNDAY);
        Cluster cluster = start(2, "queue", Map.of());
        cluster.at(MONDAY.atTime(9, 0));
        ReminderQueue slow = cluster.instance(1).context().getBean(ReminderQueue.class);
        ReminderQueue other = cluster.instance(2).context().getBean(ReminderQueue.class);
        slow.enqueueOverdue(MONDAY);
        ClaimedTask stale = slow.claim(1).getFirst();

        cluster.clock().advance(Duration.ofMinutes(6));
        List<ClaimedTask> reclaimed = other.claim(1);
        assertThat(reclaimed).as("tasks instance-2 claimed after instance-1's lease ran out")
                .extracting(ClaimedTask::id).containsExactly(stale.id());
        assertThat(other.complete(reclaimed.getFirst())).isTrue();

        assertThat(slow.complete(stale)).as("instance-1 completing the task it lost").isFalse();
        assertThat(REPORT.reminders()).isEqualTo(1);
        assertThat(REPORT.remindersBySender()).containsOnlyKeys("instance-2");
    }

    @Test
    @DisplayName("Queue: every instance adds the overdue invoices on every tick, and there is still one task per invoice")
    void enqueueingIsIdempotent() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "queue", Map.of());

        List<Integer> added = cluster.instances().stream()
                .map(instance -> instance.context().getBean(ReminderQueue.class).enqueueOverdue(MONDAY))
                .toList();

        assertThat(added).as("tasks each instance added").containsExactly(50, 0, 0);
        assertThat(REPORT.count("select count(*) from reminder_task")).isEqualTo(50);
    }

    /** instance-2 adds the tasks, claims 5 and dies before sending anything. */
    private static void crash(Cluster cluster) {
        ReminderQueue doomed = cluster.instance(2).context().getBean(ReminderQueue.class);
        doomed.enqueueOverdue(MONDAY);
        assertThat(doomed.claim(5)).hasSize(5);
        cluster.instance(2).close();
    }

    /** Stops instance-1 inside its claim transaction, right after its SELECT, until released. */
    private static final class HoldInstanceOne implements QueueListener {

        final CountDownLatch selected = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void selected(String instance, int tasks) {
            if (!instance.equals("instance-1")) {
                return;
            }
            selected.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
