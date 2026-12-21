package com.amigoscode.protection.quotes.web;

import com.amigoscode.protection.quotes.QuoteService;
import com.amigoscode.protection.quotes.domain.Application;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class QuoteController {

    private final QuoteService quoteService;

    public QuoteController(QuoteService quoteService) {
        this.quoteService = quoteService;
    }

    /** One application in, a comparison of every insurer's answer out. */
    @PostMapping("/quotes")
    ComparisonResponse quote(@RequestBody Application application) {
        return ComparisonResponse.from(quoteService.compare(application));
    }
}
