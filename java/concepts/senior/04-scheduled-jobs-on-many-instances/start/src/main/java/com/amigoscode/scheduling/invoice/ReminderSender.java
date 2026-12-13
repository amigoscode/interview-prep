package com.amigoscode.scheduling.invoice;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends one payment reminder. Writing a row to email_outbox stands in for sending the email: one row is
 * one email a customer receives.
 */
@Component
public class ReminderSender {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final String instance;

    public ReminderSender(JdbcClient jdbc, Clock clock, @Value("${app.instance}") String instance) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.instance = instance;
    }

    /**
     * Task 1. Stays broken for ever, so you can always compare against it.
     *
     * <p>Sends, then marks the invoice as reminded. The job decided to send when it loaded the invoice,
     * maybe seconds ago, and nothing here checks that nobody else has sent it since.
     */
    @Transactional
    public boolean sendNaive(Invoice invoice) {
        writeToOutbox(invoice);
        jdbc.sql("update invoice set reminder_sent_at = :now where id = :id")
                .param("now", now())
                .param("id", invoice.id())
                .update();
        return true;
    }

    /**
     * Task 4. Should send the reminder only if nobody has sent it yet, and return whether it did.
     *
     * <p>THE BUG IS HERE: this is the same code as sendNaive. It always sends, and always returns true.
     */
    @Transactional
    public boolean sendOnce(Invoice invoice) {
        writeToOutbox(invoice);
        jdbc.sql("update invoice set reminder_sent_at = :now where id = :id")
                .param("now", now())
                .param("id", invoice.id())
                .update();
        return true;
    }

    private void writeToOutbox(Invoice invoice) {
        jdbc.sql("""
                        insert into email_outbox (invoice_id, customer_id, sent_by, created_at)
                        values (:invoiceId, :customerId, :sentBy, :now)
                        """)
                .param("invoiceId", invoice.id())
                .param("customerId", invoice.customerId())
                .param("sentBy", instance)
                .param("now", now())
                .update();
    }

    private OffsetDateTime now() {
        return clock.instant().atOffset(ZoneOffset.UTC);
    }
}
