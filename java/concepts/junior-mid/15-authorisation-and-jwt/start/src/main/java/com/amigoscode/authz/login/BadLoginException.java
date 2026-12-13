package com.amigoscode.authz.login;

public class BadLoginException extends RuntimeException {

    public BadLoginException() {
        super("Wrong username or password");
    }
}
