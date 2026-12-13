package com.amigoscode.virtualthreads.exhibit;

import com.amigoscode.virtualthreads.airline.AirlineClient;
import com.amigoscode.virtualthreads.airline.AirlineQuote;
import com.amigoscode.virtualthreads.airline.AirlineUnavailableException;
import com.amigoscode.virtualthreads.threads.InFlightRequests;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * EXHIBIT for Task 6. Do not fix, do not copy.
 *
 * <p>The other way people "limit" the calls to the airline: hand every call to a fixed pool of
 * fares.max-airline-calls platform threads and wait for the Future. It does cap the airline calls.
 * It also brings back everything virtual threads removed: a pool of platform threads sized by
 * hand, an unbounded queue in front of it, and a second thread per request (the request thread
 * sits parked on Future.get while a pool thread makes the call, so anything the request thread
 * carries in a ThreadLocal is not there). Run ./demo --scenario pooled and compare.
 */
@RestController
public class PooledFareController implements DisposableBean {

    private final AirlineClient airline;
    private final InFlightRequests inFlight;
    private final ExecutorService airlinePool;

    public PooledFareController(AirlineClient airline, InFlightRequests inFlight,
                                @Value("${fares.max-airline-calls:50}") int poolSize) {
        this.airline = airline;
        this.inFlight = inFlight;
        this.airlinePool = Executors.newFixedThreadPool(poolSize,
                Thread.ofPlatform().name("airline-pool-", 1).daemon().factory());
    }

    @GetMapping("/api/fares/pooled")
    public Map<String, Object> search(@RequestParam String route) {
        try (InFlightRequests.Ticket ignored = inFlight.enter()) {
            Thread requestThread = Thread.currentThread();
            AtomicReference<Thread> callThread = new AtomicReference<>();
            AirlineQuote quote = airlinePool.submit(() -> {
                callThread.set(Thread.currentThread());
                return airline.quote(route);
            }).get();
            return Map.of("route", route, "airline", quote.airline(), "priceCents", quote.priceCents(),
                    "requestThread", requestThread.getName(), "requestThreadVirtual", requestThread.isVirtual(),
                    "airlineCalledFrom", callThread.get().getName(), "airlineCalledFromVirtual", callThread.get().isVirtual());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AirlineUnavailableException("Interrupted", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new AirlineUnavailableException("The airline call failed", e.getCause());
        }
    }

    @Override
    public void destroy() {
        airlinePool.shutdownNow();
    }
}
