package com.amigoscode.virtualthreads;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amigoscode.virtualthreads.airline.AirlineBusyException;
import com.amigoscode.virtualthreads.fares.FareController;
import com.amigoscode.virtualthreads.fares.FareQuote;
import com.amigoscode.virtualthreads.fares.FareService;
import com.amigoscode.virtualthreads.fares.UnknownRouteException;
import com.amigoscode.virtualthreads.money.UnknownCurrencyException;
import com.amigoscode.virtualthreads.threads.InFlightRequests;
import java.math.BigDecimal;
import java.sql.SQLTransientConnectionException;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Unit tests for the HTTP contract: no Spring context, no database, FareService is a stub. They pass
 * from the start and must keep passing: whatever you change, a search that cannot be served gets a
 * clear error, never a 500.
 */
@Tag("baseline")
class FareControllerTest {

    @Test
    @DisplayName("HTTP: a search returns 200 with the route, the airline, the price and the thread that served it")
    void searchReturnsTheFare() throws Exception {
        api(() -> new FareQuote("LHR-JFK", "Skyway", new BigDecimal("325.88"), "GBP", "tomcat-handler-7", true))
                .perform(get("/api/fares?route=LHR-JFK"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.route").value("LHR-JFK"))
                .andExpect(jsonPath("$.price").value(325.88))
                .andExpect(jsonPath("$.currency").value("GBP"))
                .andExpect(jsonPath("$.servedBy").value("tomcat-handler-7"))
                .andExpect(jsonPath("$.virtual").value(true));
    }

    @Test
    @DisplayName("HTTP: an unknown route returns 404 UNKNOWN_ROUTE")
    void unknownRouteReturnsNotFound() throws Exception {
        api(() -> {
            throw new UnknownRouteException("XXX-YYY");
        }).perform(get("/api/fares?route=XXX-YYY"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("UNKNOWN_ROUTE"));
    }

    @Test
    @DisplayName("HTTP: an unknown currency returns 400 UNKNOWN_CURRENCY")
    void unknownCurrencyReturnsBadRequest() throws Exception {
        api(() -> {
            throw new UnknownCurrencyException("XYZ");
        }).perform(get("/api/fares?route=LHR-JFK&currency=XYZ"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_CURRENCY"));
    }

    @Test
    @DisplayName("HTTP: the airline refusing the call (429 Too Many Requests) returns 503 AIRLINE_BUSY")
    void airlineBusyReturnsServiceUnavailable() throws Exception {
        api(() -> {
            throw new AirlineBusyException("The airline answered 429 Too Many Requests for LHR-JFK");
        }).perform(get("/api/fares?route=LHR-JFK"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AIRLINE_BUSY"));
    }

    @Test
    @DisplayName("HTTP: no database connection within the timeout returns 503 DB_POOL_TIMEOUT, not a 500")
    void poolTimeoutReturnsServiceUnavailable() throws Exception {
        api(() -> {
            throw new CannotCreateTransactionException("Could not open JDBC Connection for transaction",
                    new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 2000ms"));
        }).perform(get("/api/fares?route=LHR-JFK"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DB_POOL_TIMEOUT"));
    }

    /** The controller wired to a FareService whose search does whatever the test says. */
    private static MockMvc api(Supplier<FareQuote> search) {
        FareService stub = new FareService(null, null, null, null, 50) {
            @Override
            public FareQuote search(String route, String currency) {
                return search.get();
            }
        };
        return MockMvcBuilders.standaloneSetup(new FareController(stub, null, new InFlightRequests()))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }
}
