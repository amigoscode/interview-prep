package com.amigoscode.sqsvisibility.job;

/** Renders the invoice PDF. The slow part of a job, and the part that can crash. */
public interface InvoiceRenderer {

    void render(JobDelivery delivery);
}
