package com.amigoscode.realdb.subscription;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SubscriptionController {

    public record NewSubscriber(String email) {
    }

    private final SubscriptionService subscriptions;

    public SubscriptionController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    /** 201 for a new subscriber, 200 if the address was already subscribed. */
    @PostMapping("/api/subscribers")
    public ResponseEntity<Map<String, String>> subscribe(@RequestBody NewSubscriber request) {
        SubscriptionService.Outcome outcome = subscriptions.subscribe(request.email());
        HttpStatus status = outcome == SubscriptionService.Outcome.SUBSCRIBED ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(Map.of("outcome", outcome.name()));
    }
}
