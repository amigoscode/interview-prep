package com.amigoscode.scheduling.invoice;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InvoiceStore {

    private final JdbcClient jdbc;

    public InvoiceStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The invoices the job should send a reminder for today: the unpaid ones that fell due yesterday, and
     * have not had a reminder yet.
     *
     * <p>Task 6. THE BUG IS HERE: "yesterday" only. If no run succeeds on a given day, the invoices that
     * fell due the day before are never picked by any later run.
     */
    public List<Invoice> dueForReminder(LocalDate today) {
        return jdbc.sql("""
                        select id, customer_id, due_date
                          from invoice
                         where due_date = :yesterday
                           and paid_at is null
                           and reminder_sent_at is null
                         order by id
                        """)
                .param("yesterday", today.minusDays(1))
                .query(Invoice.class)
                .list();
    }
}
