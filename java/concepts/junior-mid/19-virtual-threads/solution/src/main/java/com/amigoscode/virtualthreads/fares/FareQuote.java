package com.amigoscode.virtualthreads.fares;

import java.math.BigDecimal;

/**
 * The answer to a search. {@code servedBy} and {@code virtual} are not something a real API would
 * return: they are here so you can see which thread did the work.
 */
public record FareQuote(String route, String airline, BigDecimal price, String currency, String servedBy, boolean virtual) {
}
