package com.amigoscode.authz.invoice;

/** What the API returns for an invoice. */
public record InvoiceResponse(long id, String merchantId, String number, String customer, long amountCents,
                              InvoiceStatus status, String updatedBy) {

    public static InvoiceResponse from(Invoice invoice) {
        return new InvoiceResponse(invoice.getId(), invoice.getMerchantId(), invoice.getNumber(),
                invoice.getCustomer(), invoice.getAmountCents(), invoice.getStatus(), invoice.getUpdatedBy());
    }
}
