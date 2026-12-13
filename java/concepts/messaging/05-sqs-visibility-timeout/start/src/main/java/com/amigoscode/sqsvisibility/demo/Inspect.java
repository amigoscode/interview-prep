package com.amigoscode.sqsvisibility.demo;

import com.amigoscode.sqsvisibility.sqs.Queues;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Shows the queue's attributes as SQS reports them, the jobs a worker is busy with right now and
 * their receive counts, and every job that ran more than once. Run it with ./inspect (or .\inspect
 * on Windows) in a second terminal while ./demo --pause is running, or after ./demo.
 */
public final class Inspect {

    private static final String IN_FLIGHT = """
            select job_id as job, worker, receive_count,
                   round(extract(epoch from (clock_timestamp() - started_at)) * 1000) as running_ms
              from job_run
             where outcome is null
             order by started_at
            """;

    private static final String WAITING_TO_COME_BACK = """
            select r.job_id as job, r.worker as crashed_on, r.receive_count,
                   round(extract(epoch from (clock_timestamp() - r.finished_at)) * 1000) as crashed_ms_ago
              from job_run r
             where r.outcome = 'CRASHED'
               and r.started_at = (select max(started_at) from job_run x where x.job_id = r.job_id)
               and not exists (select 1 from job_run s where s.job_id = r.job_id and s.outcome = 'SENT')
             order by r.finished_at
            """;

    private static final String MORE_THAN_ONCE = """
            select job_id as job,
                   count(*) as runs,
                   count(*) filter (where outcome = 'SENT') as emails_sent,
                   string_agg(worker || ':' || receive_count || ':' || coalesce(outcome, 'RUNNING'), '  ' order by started_at)
                       as "runs (worker:receive count:outcome)"
              from job_run
             group by job_id
            having count(*) > 1
             order by job_id
            """;

    private static final String TOTALS = """
            select count(distinct job_id) as jobs_seen,
                   count(*) as runs,
                   count(*) filter (where outcome = 'SENT') as emails_sent,
                   count(*) filter (where outcome = 'CRASHED') as crashed,
                   count(*) filter (where outcome = 'SKIPPED_DUPLICATE') as skipped,
                   count(*) filter (where outcome is null) as running
              from job_run
            """;

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        for (String arg : args) {
            if (arg.equals("--watch")) {
                watch = true;
            } else {
                System.out.println("Usage: ./inspect [--watch]     (Windows: .\\inspect [--watch])");
                System.out.println();
                System.out.println("  --watch   refresh every second for one minute (Ctrl+C to stop)");
                return;
            }
        }
        if (!Services.areUp()) {
            return;
        }
        try (SqsClient sqs = Services.sqsClient(); Connection connection = Services.connect()) {
            int rounds = watch ? 60 : 1;
            for (int round = 0; round < rounds; round++) {
                snapshot(sqs, connection);
                if (round < rounds - 1) {
                    Thread.sleep(1000);
                }
            }
        }
    }

    private static void snapshot(SqsClient sqs, Connection connection) throws SQLException {
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS")) + " ====");
        System.out.println();
        List<String> urls = sqs.listQueues(b -> b.queueNamePrefix(Queues.DEMO_QUEUE_PREFIX)).queueUrls();
        if (urls.isEmpty()) {
            System.out.println("QUEUE");
            System.out.println("  There is no demo queue yet. Run ./demo first.");
            return;
        }
        String url = urls.stream().max(Comparator.naturalOrder()).orElseThrow();
        System.out.println("QUEUE \"" + url.substring(url.lastIndexOf('/') + 1) + "\", the latest ./demo run (GetQueueAttributes)");
        Map<QueueAttributeName, String> attributes =
                sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.ALL)).attributes();
        attribute(attributes, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "visible: waiting to be received");
        attribute(attributes, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE, "in flight: received, not deleted yet");
        attribute(attributes, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED, "delayed: sent with a delay that has not passed");
        attribute(attributes, QueueAttributeName.VISIBILITY_TIMEOUT, "seconds a received message stays hidden");
        attribute(attributes, QueueAttributeName.RECEIVE_MESSAGE_WAIT_TIME_SECONDS, "seconds a receive waits by default (long polling)");

        System.out.println();
        System.out.println("BEING WORKED ON RIGHT NOW (job_run rows with no outcome yet)");
        if (printTable(connection, IN_FLIGHT) == 0) {
            System.out.println("  none");
        }
        System.out.println();
        System.out.println("CRASHED, WAITING FOR THE VISIBILITY TIMEOUT TO BRING THEM BACK");
        if (printTable(connection, WAITING_TO_COME_BACK) == 0) {
            System.out.println("  none");
        }
        System.out.println();
        System.out.println("JOBS THAT RAN MORE THAN ONCE");
        if (printTable(connection, MORE_THAN_ONCE) == 0) {
            System.out.println("  none");
        }
        System.out.println();
        System.out.println("TOTALS");
        printTable(connection, TOTALS);
        System.out.println();
        System.out.println("SQS has no call that lists in-flight messages. The middle sections come from the job_run");
        System.out.println("table, which every worker writes when it starts and finishes a job.");
    }

    private static void attribute(Map<QueueAttributeName, String> attributes, QueueAttributeName name, String meaning) {
        System.out.printf("  %-38s %4s   %s%n", name.toString(), attributes.getOrDefault(name, "?"), meaning);
    }

    /** Prints a query result as a plain text table and returns the number of rows. */
    private static int printTable(Connection connection, String sql) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            int columns = result.getMetaData().getColumnCount();
            String[] header = new String[columns];
            for (int c = 0; c < columns; c++) {
                header[c] = result.getMetaData().getColumnLabel(c + 1);
            }
            rows.add(header);
            while (result.next()) {
                String[] row = new String[columns];
                for (int c = 0; c < columns; c++) {
                    String value = result.getString(c + 1);
                    row[c] = value == null ? "" : value;
                }
                rows.add(row);
            }
        }
        if (rows.size() == 1) {
            return 0;
        }
        int[] widths = new int[rows.get(0).length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder("  ");
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
        return rows.size() - 1;
    }

    private Inspect() {
    }
}
