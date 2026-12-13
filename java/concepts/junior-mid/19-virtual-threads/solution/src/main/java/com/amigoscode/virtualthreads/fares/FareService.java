package com.amigoscode.virtualthreads.fares;

import com.amigoscode.virtualthreads.airline.AirlineClient;
import com.amigoscode.virtualthreads.airline.AirlineQuote;
import com.amigoscode.virtualthreads.airline.AirlineUnavailableException;
import com.amigoscode.virtualthreads.money.ExchangeRates;
import java.math.BigDecimal;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * A fare search: look up the route, ask the airline for a price (slow), convert it into the
 * customer's currency, save the search.
 */
@Service
public class FareService {

    private final RouteRepository routes;
    private final SearchRepository searches;
    private final AirlineClient airline;
    private final ExchangeRates rates;

    /**
     * At most fares.max-airline-calls calls to the airline at the same time. A request over the
     * limit waits here for a permit, on its own virtual thread, instead of being refused by the
     * airline with a 429.
     */
    private final Semaphore airlineCalls;

    public FareService(RouteRepository routes, SearchRepository searches, AirlineClient airline, ExchangeRates rates,
                       @Value("${fares.max-airline-calls:50}") int maxAirlineCalls) {
        this.routes = routes;
        this.searches = searches;
        this.airline = airline;
        this.rates = rates;
        this.airlineCalls = new Semaphore(maxAirlineCalls);
    }

    /**
     * Not @Transactional: a transaction holds a database connection from its first statement to
     * its commit, and this method spends half a second waiting for the airline. Each statement
     * below borrows a connection for a few milliseconds and gives it straight back.
     */
    public FareQuote search(String routeCode, String currency) {
        Route route = routes.find(routeCode).orElseThrow(() -> new UnknownRouteException(routeCode));

        AirlineQuote quote = askAirline(route.code());

        BigDecimal price = rates.fromUsd(quote.priceCents(), currency);
        Thread thread = Thread.currentThread();
        FareQuote fare = new FareQuote(route.code(), quote.airline(), price, currency, thread.getName(), thread.isVirtual());
        searches.save(fare);
        return fare;
    }

    private AirlineQuote askAirline(String route) {
        try {
            airlineCalls.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AirlineUnavailableException("Interrupted while waiting for a free airline call", e);
        }
        try {
            return airline.quote(route);
        } finally {
            airlineCalls.release();
        }
    }
}
