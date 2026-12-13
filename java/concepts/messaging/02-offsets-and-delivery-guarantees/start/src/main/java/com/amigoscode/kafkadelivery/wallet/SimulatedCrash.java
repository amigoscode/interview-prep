package com.amigoscode.kafkadelivery.wallet;

/** Thrown by CrashSimulator: the wallet service "dies" at this point. */
public class SimulatedCrash extends RuntimeException {

    public SimulatedCrash(String message) {
        super(message);
    }
}
