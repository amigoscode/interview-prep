package com.amigoscode.sqsdlq.account;

/** The fraud service did not answer in time. A temporary failure: the next attempt may well work. */
public class FraudCheckUnavailableException extends RuntimeException {

    public FraudCheckUnavailableException(String message) {
        super(message);
    }
}
