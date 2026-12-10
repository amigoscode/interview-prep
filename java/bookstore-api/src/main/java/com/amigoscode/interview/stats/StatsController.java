package com.amigoscode.interview.stats;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class StatsController {

    private final StatsService statsService;

    public StatsController(StatsService statsService) {
        this.statsService = statsService;
    }

    // A literal segment wins over /api/books/{id}, so "stats" is never parsed as an id.
    @GetMapping("/api/books/stats")
    public ResponseEntity<BookStats> getStats() {
        return ResponseEntity.ok(statsService.getStats());
    }

}
