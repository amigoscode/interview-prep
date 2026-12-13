package com.amigoscode.outbox.order;

/** What happened to an order. The label is what goes on the wire and into the outbox. */
public enum EventType {
    PLACED("OrderPlaced"),
    CANCELLED("OrderCancelled");

    private final String label;

    EventType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static EventType fromLabel(String label) {
        for (EventType type : values()) {
            if (type.label.equals(label)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown event type: " + label);
    }
}
