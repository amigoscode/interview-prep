package com.amigoscode.scheduling.job;

import com.amigoscode.scheduling.invoice.Invoice;
import com.amigoscode.scheduling.invoice.InvoiceStore;
import com.amigoscode.scheduling.invoice.ReminderSender;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What the job does once it has decided to run: load the overdue invoices, send a reminder for each.
 * Every strategy in this package calls this. They only differ in what they do before it.
 */
@Component
public class DueReminders {

    private final InvoiceStore invoices;
    private final ReminderSender sender;
    private final Clock clock;
    private final ZoneId zone;
    private final boolean conditionalWrite;
    private final String instance;
    private final JobListener listener;

    public DueReminders(InvoiceStore invoices, ReminderSender sender, Clock clock,
                        @Value("${app.reminders.zone}") ZoneId zone,
                        @Value("${app.reminders.write}") String write,
                        @Value("${app.instance}") String instance,
                        ObjectProvider<JobListener> listener) {
        this.invoices = invoices;
        this.sender = sender;
        this.clock = clock;
        this.zone = zone;
        this.conditionalWrite = switch (write) {
            case "conditional" -> true;
            case "check-then-act" -> false;
            default -> throw new IllegalArgumentException("app.reminders.write must be conditional or check-then-act, not " + write);
        };
        this.instance = instance;
        this.listener = listener.getIfAvailable(() -> JobListener.NONE);
    }

    /** Sends the reminders that are due and returns how many it sent. */
    public int sendAll() {
        LocalDate today = LocalDate.now(clock.withZone(zone));
        List<Invoice> due = invoices.dueForReminder(today);
        listener.loaded(instance, due.size());
        int sent = 0;
        for (Invoice invoice : due) {
            boolean wasSent = conditionalWrite ? sender.sendOnce(invoice) : sender.sendNaive(invoice);
            if (wasSent) {
                sent++;
            }
        }
        listener.finished(instance, due.size(), sent);
        return sent;
    }
}
