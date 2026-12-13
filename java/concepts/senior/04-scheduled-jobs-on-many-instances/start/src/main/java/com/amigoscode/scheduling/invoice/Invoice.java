package com.amigoscode.scheduling.invoice;

import java.time.LocalDate;

/** An unpaid invoice the job may send a reminder for. */
public record Invoice(long id, long customerId, LocalDate dueDate) {
}
