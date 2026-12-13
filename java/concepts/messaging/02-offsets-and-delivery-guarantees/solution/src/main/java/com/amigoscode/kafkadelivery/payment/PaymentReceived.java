package com.amigoscode.kafkadelivery.payment;

import java.util.UUID;

/**
 * The payments service publishes one of these for every payment into a wallet. The value on the
 * topic is plain text, for example {@code 6f1c2a9e-...:wallet-03:1500}.
 *
 * @param eventId     unique per event, chosen by the payments service when it creates the event. It
 *                    stays the same however often the event is sent or delivered.
 * @param walletId    the wallet to credit. Also the record key, so one wallet's payments stay in order.
 * @param amountCents the amount in cents (1500 = 15.00). Never a double for money.
 */
public record PaymentReceived(String eventId, String walletId, long amountCents) {

    public PaymentReceived {
        if (eventId == null || eventId.isBlank() || eventId.contains(":")) {
            throw new IllegalArgumentException("Bad event id: " + eventId);
        }
        if (walletId == null || walletId.isBlank() || walletId.contains(":")) {
            throw new IllegalArgumentException("Bad wallet id: " + walletId);
        }
        if (amountCents <= 0) {
            throw new IllegalArgumentException("Amount must be positive: " + amountCents);
        }
    }

    /** A new event with a fresh id, the way the payments service creates one. */
    public static PaymentReceived create(String walletId, long amountCents) {
        return new PaymentReceived(UUID.randomUUID().toString(), walletId, amountCents);
    }

    public String toValue() {
        return eventId + ":" + walletId + ":" + amountCents;
    }

    public static PaymentReceived parse(String value) {
        String[] parts = value.split(":");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Not a PaymentReceived value: " + value);
        }
        return new PaymentReceived(parts[0], parts[1], Long.parseLong(parts[2]));
    }

    /** The first 8 characters of the event id, enough to tell events apart in the output. */
    public String shortId() {
        return eventId.length() > 8 ? eventId.substring(0, 8) : eventId;
    }
}
