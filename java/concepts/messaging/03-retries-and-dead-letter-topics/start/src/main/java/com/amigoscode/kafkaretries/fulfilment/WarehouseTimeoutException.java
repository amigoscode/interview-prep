package com.amigoscode.kafkaretries.fulfilment;

/** The warehouse did not answer in time. The next try may well work. */
public class WarehouseTimeoutException extends RuntimeException {

    public WarehouseTimeoutException(String message) {
        super(message);
    }
}
