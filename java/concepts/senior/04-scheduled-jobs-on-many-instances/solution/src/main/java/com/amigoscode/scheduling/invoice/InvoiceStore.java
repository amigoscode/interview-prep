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
     * The invoices the job should send a reminder for today.
     *
     * <p>Task 6: every unpaid invoice that is overdue and has not had a reminder yet, however long ago it
     * fell due. A run that was missed (all instances down, or every run failing) is caught up by the next
     * one, and an invoice that has been reminded is never picked again.
     */
    public List<Invoice> dueForReminder(LocalDate today) {
        return jdbc.sql("""
                        select id, customer_id, due_date
                          from invoice
                         where due_date < :today
                           and paid_at is null
                           and reminder_sent_at is null
                         order by id
                        """)
                .param("today", today)
                .query(Invoice.class)
                .list();
    }
}
