package com.amigoscode.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.deploy.Instance;
import com.amigoscode.scheduling.support.PostgresTest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.scheduling.support.SimpleTriggerContext;

@Tag("task6")
class TimeIT extends PostgresTest {

    private static final List<String> STRATEGIES = List.of("no-lock", "shedlock", "advisory-session", "advisory", "queue");

    @Test
    @DisplayName("Without a zone, Spring reads a cron in the JVM's time zone: on a UTC server \"0 0 9-17 * * *\" first fires at 10:00 London time in July (this documents the trap)")
    void withoutAZoneACronRunsInServerTime() {
        CronTrigger noZone = new CronTrigger("0 0 9-17 * * *");

        Instant next = noZone.nextExecution(new SimpleTriggerContext(Clock.fixed(utc("2026-07-06T05:00:00Z"), ZoneOffset.UTC)));

        assertThat(next).isEqualTo(utc("2026-07-06T09:00:00Z"));
        assertThat(next.atZone(Cluster.LONDON).getHour()).as("hour in London").isEqualTo(10);
    }

    @Test
    @DisplayName("Every reminder job's cron runs on London time: its first run is 08:00 UTC in July (summer time) and 09:00 UTC in January")
    void everyJobRunsOnLondonTime() {
        for (String strategy : STRATEGIES) {
            Instance instance = start(1, strategy, Map.of()).instance(1);

            assertThat(instance.nextRun(utc("2026-07-06T05:00:00Z"))).as(strategy + ": first run on Mon 6 July")
                    .isEqualTo(utc("2026-07-06T08:00:00Z"));
            assertThat(instance.nextRun(utc("2026-01-12T05:00:00Z"))).as(strategy + ": first run on Mon 12 January")
                    .isEqualTo(utc("2026-01-12T09:00:00Z"));
        }
    }

    @Test
    @DisplayName("Spring does not catch up: an instance that starts on Wednesday morning, after a Tuesday with no runs, plans its next run for Wednesday (this documents it)")
    void springDoesNotCatchUpMissedRuns() {
        LocalDate wednesday = MONDAY.plusDays(2);
        Cluster cluster = startAt(1, "no-lock", Map.of(), null, wednesday.atTime(8, 0));

        Instant next = cluster.instance(1).nextRun(cluster.clock().instant());

        assertThat(next).isAfter(cluster.clock().instant());
        assertThat(next.atZone(Cluster.LONDON).toLocalDate()).as("day of the next run, in London").isEqualTo(wednesday);
    }

    @Test
    @DisplayName("A day with no runs: Wednesday's run reminds every overdue invoice that has had no reminder, Tuesday's included, each exactly once")
    void theNextRunCatchesUpOnAMissedDay() throws Exception {
        overdueInvoices(10, SUNDAY);
        overdueInvoices(10, MONDAY);
        overdueInvoices(10, MONDAY.plusDays(1));
        Cluster cluster = start(1, "no-lock", Map.of());

        cluster.at(MONDAY.atTime(9, 0));
        Cluster.join(cluster.instance(1).tick());
        assertThat(REPORT.reminders()).as("reminders after Monday's run").isEqualTo(10);

        // Tuesday: no instance is up, no run happens.
        cluster.at(MONDAY.plusDays(2).atTime(9, 0));
        Cluster.join(cluster.instance(1).tick());

        assertThat(REPORT.invoicesReminded()).as("invoices reminded after Wednesday's run").isEqualTo(30);
        assertThat(REPORT.duplicates()).isZero();
    }

    private static Instant utc(String instant) {
        return Instant.parse(instant);
    }
}
