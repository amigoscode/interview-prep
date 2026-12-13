package com.amigoscode.virtualthreads.airline;

/** What the airline answers: its name and the price in US cents. */
public record AirlineQuote(String airline, long priceCents) {
}
