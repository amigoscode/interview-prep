package com.amigoscode.virtualthreads.airline;

/**
 * Asks an airline for the price of a route. A blocking call: the calling thread waits until the
 * airline answers, which takes about half a second.
 */
public interface AirlineClient {

    AirlineQuote quote(String route);
}
