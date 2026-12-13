package com.amigoscode.sqsdlq.demo;

import com.amigoscode.sqsdlq.sqs.Queues;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Shows both queues of the latest ./demo run as SQS reports them, the messages waiting in the
 * dead-letter queue, the failed attempts, and every account's balance with its history. Run it with
 * ./inspect (or .\inspect on Windows) after ./demo, or in a second terminal while ./demo --pause runs.
 */
public final class Inspect {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private static final String FAILED_ATTEMPTS = """
            select label as event, coalesce(account_id, '?') as account, count(*) as failed_attempts,
                   max(receive_count) as last_receive_count,
                   left(max(error), 160) as error
              from event_attempt
             where outcome = 'FAILED'
             group by label, account_id
             order by label
            """;

    private static final String BEING_HANDLED = """
            select label as event, worker, receive_count,
                   round(extract(epoch from (clock_timestamp() - started_at)) * 1000) as running_ms
              from event_attempt
             where outcome is null
             order by started_at
            """;

    private static final String BALANCES = """
            select a.id as account, a.balance,
                   (select string_agg(e.type || ' ' || e.amount || ' ' || e.outcome, ', ' order by e.id)
                      from ledger_entry e where e.account_id = a.id) as "ledger entries, in the order handled"
              from account a
             order by a.id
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
        System.out.println("==== " + LocalTime.now().format(CLOCK) + " ====");
        System.out.println();
        List<String> urls = sqs.listQueues(b -> b.queueNamePrefix(Queues.DEMO_QUEUE_PREFIX)).queueUrls();
        String source = urls.stream().filter(url -> !Queues.nameOf(url).contains("-dlq")).max(Comparator.naturalOrder()).orElse(null);
        if (source == null) {
            System.out.println("QUEUES");
            System.out.println("  There is no demo queue yet. Run ./demo first.");
            return;
        }
        String deadLetterName = Queues.nameOf(source).endsWith(".fifo")
                ? Queues.nameOf(source).replace(".fifo", "-dlq.fifo")
                : Queues.nameOf(source) + "-dlq";
        String deadLetter = urls.stream().filter(url -> Queues.nameOf(url).equals(deadLetterName)).findFirst().orElse(null);

        System.out.println("SOURCE QUEUE \"" + Queues.nameOf(source) + "\", the latest ./demo run (GetQueueAttributes)");
        Map<String, String> sourceAttributes = attributes(sqs, source);
        printAttributes(sourceAttributes);
        printAttribute(sourceAttributes, "RedrivePolicy",
                "where a message goes after maxReceiveCount receives; - means it stays for ever");
        if (deadLetter == null) {
            return;
        }
        System.out.println();
        System.out.println("DEAD-LETTER QUEUE \"" + deadLetterName + "\"");
        Map<String, String> deadLetterAttributes = attributes(sqs, deadLetter);
        printAttributes(deadLetterAttributes);
        int depth = number(deadLetterAttributes, "ApproximateNumberOfMessages")
                + number(deadLetterAttributes, "ApproximateNumberOfMessagesNotVisible");
        if (depth > 0) {
            System.out.println("  Someone should be paged: " + depth + " event(s) a customer is waiting for.");
        } else if (!sourceAttributes.containsKey("RedrivePolicy")) {
            System.out.println("  Empty, because nothing can reach it: the source queue has no redrive policy.");
        } else {
            System.out.println("  Empty, as it should be.");
        }

        System.out.println();
        System.out.println("MESSAGES IN THE DEAD-LETTER QUEUE (ReceiveMessage with VisibilityTimeout 0)");
        List<Message> messages = sqs.receiveMessage(b -> b.queueUrl(deadLetter).maxNumberOfMessages(10).visibilityTimeout(0)
                .messageSystemAttributeNames(MessageSystemAttributeName.ALL)).messages();
        if (messages.isEmpty()) {
            System.out.println("  none");
        } else {
            System.out.println("  A peek is a receive: each message's receive count is one higher every time you look.");
            System.out.println("  sent_at and age_s come from SentTimestamp: when the producer sent it, not when it moved here.");
            System.out.println("  receive_count  sent_at       age_s  group   body");
            for (Message message : messages) {
                Map<String, String> a = message.attributesAsStrings();
                String sentAt = a.get("SentTimestamp") == null ? "?"
                        : LocalTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(a.get("SentTimestamp"))), ZoneId.systemDefault()).format(CLOCK);
                String body = message.body().length() > 100 ? message.body().substring(0, 100) + "..." : message.body();
                String age = a.get("SentTimestamp") == null ? "?"
                        : String.valueOf((System.currentTimeMillis() - Long.parseLong(a.get("SentTimestamp"))) / 1000);
                System.out.printf("  %13s  %-12s  %5s  %-6s  %s%n", a.getOrDefault("ApproximateReceiveCount", "?"), sentAt, age,
                        a.getOrDefault("MessageGroupId", "-"), body);
            }
        }

        System.out.println();
        System.out.println("FAILED ATTEMPTS (event_attempt)");
        if (printTable(connection, FAILED_ATTEMPTS) == 0) {
            System.out.println("  none");
        }
        System.out.println();
        System.out.println("BEING HANDLED RIGHT NOW (event_attempt rows with no outcome yet)");
        if (printTable(connection, BEING_HANDLED) == 0) {
            System.out.println("  none");
        }
        System.out.println();
        System.out.println("BALANCES (account and ledger_entry)");
        if (printTable(connection, BALANCES) == 0) {
            System.out.println("  none");
        }
    }

    private static Map<String, String> attributes(SqsClient sqs, String url) {
        return sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.ALL)).attributesAsStrings();
    }

    private static void printAttributes(Map<String, String> attributes) {
        printAttribute(attributes, "ApproximateNumberOfMessages", "visible: waiting to be received");
        printAttribute(attributes, "ApproximateNumberOfMessagesNotVisible", "in flight: received, not deleted yet");
        printAttribute(attributes, "ApproximateNumberOfMessagesDelayed", "delayed: sent with a delay that has not passed");
        printAttribute(attributes, "VisibilityTimeout", "seconds a received message stays hidden");
        printAttribute(attributes, "FifoQueue", "true for a FIFO queue (absent: standard)");
        printAttribute(attributes, "ContentBasedDeduplication", "FIFO: deduplicate on a hash of the body");
        printAttribute(attributes, "QueueArn", "how a redrive policy names this queue");
    }

    private static void printAttribute(Map<String, String> attributes, String name, String meaning) {
        String value = attributes.getOrDefault(name, "-");
        if (value.length() > 20) {
            System.out.printf("  %-38s %s%n  %-38s %s%n", name, value, "", "(" + meaning + ")");
        } else {
            System.out.printf("  %-38s %5s   %s%n", name, value, meaning);
        }
    }

    private static int number(Map<String, String> attributes, String name) {
        String value = attributes.get(name);
        return value == null ? 0 : Integer.parseInt(value);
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
