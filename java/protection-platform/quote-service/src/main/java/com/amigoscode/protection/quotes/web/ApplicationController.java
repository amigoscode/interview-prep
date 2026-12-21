package com.amigoscode.protection.quotes.web;

import com.amigoscode.protection.quotes.QuoteService;
import com.amigoscode.protection.quotes.domain.Applicant;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.ApplicationRepository;
import com.amigoscode.protection.quotes.domain.Cover;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Save an application now, get quotes for it later. */
@RestController
public class ApplicationController {

    private final ApplicationRepository applications;
    private final QuoteService quoteService;

    public ApplicationController(ApplicationRepository applications, QuoteService quoteService) {
        this.applications = applications;
        this.quoteService = quoteService;
    }

    record SavedApplication(UUID id, Applicant applicant, Cover cover, List<String> disclosures) {
        static SavedApplication of(UUID id, Application application) {
            return new SavedApplication(id, application.applicant(), application.cover(), application.disclosures());
        }
    }

    @PostMapping("/applications")
    ResponseEntity<SavedApplication> save(@RequestBody Application application) {
        UUID id = applications.save(application);
        return ResponseEntity.created(URI.create("/applications/" + id)).body(SavedApplication.of(id, application));
    }

    @GetMapping("/applications/{id}")
    SavedApplication find(@PathVariable UUID id) {
        return SavedApplication.of(id, load(id));
    }

    @PostMapping("/applications/{id}/quotes")
    ComparisonResponse quote(@PathVariable UUID id) {
        return ComparisonResponse.from(quoteService.compare(load(id)));
    }

    private Application load(UUID id) {
        return applications.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No application " + id));
    }
}
