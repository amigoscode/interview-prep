package com.amigoscode.authz.invoice;

/** A 404. Thrown for an id that does not exist AND for an id that belongs to another merchant. */
public class InvoiceNotFoundException extends RuntimeException {

    public InvoiceNotFoundException(long id) {
        super("Invoice " + id + " not found");
    }
}
