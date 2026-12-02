package com.amigoscode.money.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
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

    /**
     * numeric(19,2) in schema.sql: 17 digits before the point, 2 after, stored as decimal digits.
     * precision and scale tell Hibernate the same thing, for when it generates or checks the schema.
     */
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal refunded;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(name = "captured_on", nullable = false)
    private LocalDate capturedOn;

    protected Payment() {
    }

    public Payment(BigDecimal amount, LocalDate capturedOn) {
        this.amount = amount;
        this.refunded = BigDecimal.ZERO;
        this.status = PaymentStatus.CAPTURED;
        this.capturedOn = capturedOn;
    }

    /** Refunds part or all of the payment. compareTo, never == or equals: 19.99 and 19.990 are the same money. */
    public void refund(BigDecimal refund) {
        BigDecimal refundedAfter = refunded.add(refund);
        if (refundedAfter.compareTo(amount) > 0) {
            throw new RefundExceedsCapturedException(id, refund, refundedAfter, amount);
        }
        refunded = refundedAfter;
        status = refunded.compareTo(amount) == 0 ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED;
    }

    public Long getId() {
        return id;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getRefunded() {
        return refunded;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public LocalDate getCapturedOn() {
        return capturedOn;
    }
}
