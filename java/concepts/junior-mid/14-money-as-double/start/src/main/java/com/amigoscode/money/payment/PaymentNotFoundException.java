package com.amigoscode.money.payment;

public class PaymentNotFoundException extends RuntimeException {

    public PaymentNotFoundException(long id) {
        super("Payment " + id + " does not exist");
    }
}
