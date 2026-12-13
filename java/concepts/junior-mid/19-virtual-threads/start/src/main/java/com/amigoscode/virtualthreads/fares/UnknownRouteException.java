package com.amigoscode.virtualthreads.fares;

public class UnknownRouteException extends RuntimeException {

    public UnknownRouteException(String route) {
        super("Unknown route: " + route);
    }
}
