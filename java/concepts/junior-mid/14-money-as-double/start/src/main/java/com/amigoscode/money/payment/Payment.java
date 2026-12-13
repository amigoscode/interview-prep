package com.amigoscode.money.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Currency;

/** One card payment, captured in euros. Refunds are added up in {@code refunded}. */
@Entity
@Table(name = "payment")
public class Payment {

    /** The shop only takes euros. */
    public static final Currency CURRENCY = Currency.getInstance("EUR");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private double amount;

    @Column(nullable = false)
    private double refunded;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(name = "captured_on", nullable = false)
    private LocalDate capturedOn;

    protected Payment() {
    }

    public Payment(double amount, LocalDate capturedOn) {
        this.amount = amount;
        this.refunded = 0;
        this.status = PaymentStatus.CAPTURED;
        this.capturedOn = capturedOn;
    }

    /** Refunds part or all of the payment. */
    public void refund(double refund) {
        double refundedAfter = refunded + refund;
        if (refundedAfter > amount) {
            throw new RefundExceedsCapturedException(id, refund, refundedAfter, amount);
        }
        refunded = refundedAfter;
        status = refunded == amount ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED;
    }

    public Long getId() {
        return id;
    }

    public double getAmount() {
        return amount;
    }

    public double getRefunded() {
        return refunded;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public LocalDate getCapturedOn() {
        return capturedOn;
    }
}
