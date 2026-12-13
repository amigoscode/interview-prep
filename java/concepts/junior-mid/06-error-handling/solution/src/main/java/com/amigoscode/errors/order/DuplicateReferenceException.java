package com.amigoscode.errors.order;

/** Another order already has this reference. The message is ours: no SQL, no constraint name. */
public class DuplicateReferenceException extends RuntimeException {

    public DuplicateReferenceException(String reference) {
        super("An order with reference " + reference + " already exists");
    }
}
