package com.amigoscode.realdb.subscription;

public class InvalidEmailException extends RuntimeException {

    public InvalidEmailException(String email) {
        super("Not an email address: " + email);
    }
}
