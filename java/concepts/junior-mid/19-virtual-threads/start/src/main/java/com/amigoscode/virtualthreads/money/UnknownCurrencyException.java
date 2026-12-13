package com.amigoscode.virtualthreads.money;

public class UnknownCurrencyException extends RuntimeException {

    public UnknownCurrencyException(String currency) {
        super("Unknown currency: " + currency);
    }
}
