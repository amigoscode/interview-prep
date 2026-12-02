package com.amigoscode.authz.invoice;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One invoice. It belongs to exactly one merchant. */
@Entity
@Table(name = "invoice")
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String merchantId;

    private String number;

    private String customer;

    private long amountCents;

    @Enumerated(EnumType.STRING)
    private InvoiceStatus status;

    private String updatedBy;

    protected Invoice() {
    }

    public Invoice(String merchantId, String number, String customer, long amountCents, InvoiceStatus status,
                   String updatedBy) {
        this.merchantId = merchantId;
        this.number = number;
        this.customer = customer;
        this.amountCents = amountCents;
        this.status = status;
        this.updatedBy = updatedBy;
    }

    public void change(String customer, long amountCents, String updatedBy) {
        this.customer = customer;
        this.amountCents = amountCents;
        this.updatedBy = updatedBy;
    }

    public void setMerchantId(String merchantId) {
        this.merchantId = merchantId;
    }

    public void setStatus(InvoiceStatus status) {
        this.status = status;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Long getId() {
        return id;
    }

    public String getMerchantId() {
        return merchantId;
    }

    public String getNumber() {
        return number;
    }

    public String getCustomer() {
        return customer;
    }

    public long getAmountCents() {
        return amountCents;
    }

    public InvoiceStatus getStatus() {
        return status;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }
}
