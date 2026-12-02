package com.amigoscode.money.payment;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    /** What the finance team sees at the end of the day, and what is paid out to the shop's bank account. */
    public record DailyTotal(LocalDate date, int payments, double total, long payoutCents) {
    }

    private final PaymentRepository payments;
    private final Clock clock;

    public PaymentService(PaymentRepository payments, Clock clock) {
        this.payments = payments;
        this.clock = clock;
    }

    @Transactional
    public Payment capture(double amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be more than 0");
        }
        return payments.save(new Payment(amount, today()));
    }

    @Transactional
    public Payment refund(long paymentId, double amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be more than 0");
        }
        Payment payment = payments.findById(paymentId).orElseThrow(() -> new PaymentNotFoundException(paymentId));
        payment.refund(amount);
        return payment;
    }

    /** Adds the day's payments up in Java, one by one, the way a report or a reconciliation job does. */
    @Transactional(readOnly = true)
    public DailyTotal dailyTotal(LocalDate date) {
        List<Payment> captured = payments.findByCapturedOnOrderById(date);
        double total = 0;
        for (Payment payment : captured) {
            total += payment.getAmount();
        }
        // The bank file wants whole cents.
        long payoutCents = (long) (total * 100);
        return new DailyTotal(date, captured.size(), total, payoutCents);
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }
}
