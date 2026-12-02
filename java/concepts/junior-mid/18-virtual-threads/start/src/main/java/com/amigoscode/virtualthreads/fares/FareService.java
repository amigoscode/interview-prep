package com.amigoscode.virtualthreads.fares;

import com.amigoscode.virtualthreads.airline.AirlineClient;
import com.amigoscode.virtualthreads.airline.AirlineQuote;
import com.amigoscode.virtualthreads.money.ExchangeRates;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
     * TODO Task 5: at most this many calls to the airline at the same time. A search over the limit
     * must wait for its turn, not fail, and not be handed to another thread.
     */
    private final int maxAirlineCalls;

    public FareService(RouteRepository routes, SearchRepository searches, AirlineClient airline, ExchangeRates rates,
                       @Value("${fares.max-airline-calls:50}") int maxAirlineCalls) {
        this.routes = routes;
        this.searches = searches;
        this.airline = airline;
        this.rates = rates;
        this.maxAirlineCalls = maxAirlineCalls;
    }

    /**
     * TODO Task 4: this transaction takes a database connection at its first statement and keeps it
     * until it commits, so every search holds a connection for the whole airline call. With 20
     * Tomcat threads and 20 connections nobody noticed. Do not hold a connection while waiting.
     */
    @Transactional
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
        return airline.quote(route);
    }
}
