package com.amigoscode.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.invoice.Invoice;
import com.amigoscode.scheduling.invoice.InvoiceStore;
import com.amigoscode.scheduling.invoice.ReminderSender;
import com.amigoscode.scheduling.support.PostgresTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task4")
class LockExpiryIT extends PostgresTest {

    @Test
    @DisplayName("ShedLock: a run that outlives lockAtMostFor loses its lock, and the next tick starts the job on a second instance while the first is still running")
    void aRunLongerThanLockAtMostForLosesItsLock() throws Exception {
        overdueInvoices(5, SUNDAY);
        Cluster cluster = start(3, "shedlock", Map.of());

        List<String> ranAtOnce = runPastLockAtMostFor(cluster);

        assertThat(ranAtOnce).as("instances that were inside the job at 10:00").containsExactly("instance-1", "instance-2");
    }

    @Test
    @DisplayName("Lock expired mid-run: two instances run the job at once, and each invoice still gets exactly one reminder")
    void theConditionalWriteStopsTheDuplicates() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "shedlock", Map.of());

        List<String> ranAtOnce = runPastLockAtMostFor(cluster);

        assertThat(ranAtOnce).as("instances that were inside the job at 10:00").hasSize(2);
        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.duplicates()).isZero();
    }

    @Test
    @DisplayName("No lock at all, but the conditional write: three overlapping runs send 50 reminders, none twice (the lock only saves work)")
    void withoutAnyLockTheWriteStillSendsEachReminderOnce() throws Exception {
        overdueInvoices(50, SUNDAY);
        Cluster cluster = start(3, "no-lock", Map.of("app.reminders.write", "conditional"));
        cluster.at(MONDAY.atTime(9, 0));

        assertThat(cluster.overlappingTicks()).containsExactly("instance-1", "instance-2", "instance-3");

        assertThat(REPORT.reminders()).isEqualTo(50);
        assertThat(REPORT.duplicates()).isZero();
        assertThat(REPORT.invoicesReminded()).isEqualTo(50);
    }

    @Test
    @DisplayName("sendOnce twice for the same invoice: the first call sends, the second changes 0 rows and sends nothing")
    void sendOnceSendsOnlyOnce() throws Exception {
        overdueInvoices(1, SUNDAY);
        Cluster cluster = start(1, "no-lock", Map.of());
        Invoice invoice = cluster.instance(1).context().getBean(InvoiceStore.class).dueForReminder(MONDAY).getFirst();
        ReminderSender sender = cluster.instance(1).context().getBean(ReminderSender.class);

        boolean first = sender.sendOnce(invoice);
        boolean second = sender.sendOnce(invoice);

        assertThat(first).as("first sendOnce").isTrue();
        assertThat(second).as("second sendOnce for the same invoice").isFalse();
        assertThat(REPORT.reminders()).isEqualTo(1);
    }

    /**
     * 09:00: instance-1 takes the lock, loads the invoices, and is held there: the mail server is slow.
     * 10:00: still running, the lock expired at 09:50, and the 10:00 tick fires on instance-2 and
     * instance-3. Then everything finishes. Returns who was inside the job at 10:00.
     */
    private static List<String> runPastLockAtMostFor(Cluster cluster) {
        cluster.at(MONDAY.atTime(9, 0));
        List<CompletableFuture<Void>> runs = new ArrayList<>();
        runs.add(cluster.startHeld(cluster.instance(1)));
        assertThat(cluster.entered()).as("instances in the job at 09:00").containsExactly("instance-1");

        cluster.at(MONDAY.atTime(10, 0));
        runs.add(cluster.tickWhileHeld(cluster.instance(2)));
        runs.add(cluster.tickWhileHeld(cluster.instance(3)));
        List<String> inside = cluster.entered();
        cluster.release(runs);
        return inside;
    }
}
