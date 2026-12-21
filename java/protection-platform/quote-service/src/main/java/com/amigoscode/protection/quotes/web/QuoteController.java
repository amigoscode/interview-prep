package com.amigoscode.protection.quotes.web;

import com.amigoscode.protection.quotes.QuoteService;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Outcome;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class QuoteController {

    private final QuoteService quoteService;

    public QuoteController(QuoteService quoteService) {
        this.quoteService = quoteService;
    }

    /** One application in, every insurer's answer out. */
    @PostMapping("/quotes")
    public List<QuoteResponse> quote(@RequestBody Application application) {
        List<QuoteResponse> response = new ArrayList<>();
        for (Decision decision : quoteService.decide(application)) {
            double premium = 0;
            if (decision.outcome() == Outcome.ACCEPT) {
                // the loading goes on top of the standard premium
                premium = decision.standardMonthlyPremium().doubleValue() * (1 + decision.loadingPercent() / 100);
            }
            response.add(new QuoteResponse(
                    decision.insurer().id(),
                    decision.insurer().name(),
                    decision.outcome().name(),
                    premium,
                    decision.reasons()));
        }
        return response;
    }
}
