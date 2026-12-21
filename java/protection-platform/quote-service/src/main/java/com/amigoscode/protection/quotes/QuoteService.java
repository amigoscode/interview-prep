package com.amigoscode.protection.quotes;

import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.QuoteComparison;
import com.amigoscode.protection.quotes.domain.UnderwritingEngine;
import com.amigoscode.protection.quotes.domain.UnderwritingUnavailableException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Asks every insurer on the panel for a decision on one application, and compares the answers. */
@Service
public class QuoteService {

    private static final Logger log = LoggerFactory.getLogger(QuoteService.class);

    private final UnderwritingEngine underwritingEngine;
    private final List<Insurer> insurers;
    private final Clock clock;

    public QuoteService(UnderwritingEngine underwritingEngine, PlatformProperties properties, Clock clock) {
        this.underwritingEngine = underwritingEngine;
        this.insurers = properties.insurers();
        this.clock = clock;
    }

    public QuoteComparison compare(Application application) {
        int age = application.applicant().ageOn(LocalDate.now(clock));

        List<Decision> decisions = new ArrayList<>();
        for (Insurer insurer : insurers) {
            decisions.add(decide(insurer, application, age));
        }
        return QuoteComparison.of(decisions);
    }

    private Decision decide(Insurer insurer, Application application, int age) {
        try {
            return underwritingEngine.decide(insurer, application, age);
        } catch (UnderwritingUnavailableException e) {
            log.warn("No decision from {}: {}", insurer.id(), e.getMessage());
            return Decision.unavailable(insurer);
        }
    }
}
