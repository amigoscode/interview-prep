package com.amigoscode.virtualthreads.fares;

import com.amigoscode.virtualthreads.threads.InFlightRequests;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FareController {

    private final FareService fares;
    private final RouteRepository routes;
    private final InFlightRequests inFlight;

    public FareController(FareService fares, RouteRepository routes, InFlightRequests inFlight) {
        this.fares = fares;
        this.routes = routes;
        this.inFlight = inFlight;
    }

    /** GET /api/fares?route=LHR-JFK&currency=GBP: slow, it waits for the airline. */
    @GetMapping("/api/fares")
    public FareQuote search(@RequestParam String route, @RequestParam(defaultValue = "GBP") String currency) {
        try (InFlightRequests.Ticket ignored = inFlight.enter()) {
            return fares.search(route, currency);
        }
    }

    /** GET /api/routes: fast, one small query. Not counted as in flight. */
    @GetMapping("/api/routes")
    public List<Route> routes() {
        return routes.findAll();
    }
}
