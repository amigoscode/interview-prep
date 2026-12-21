package com.amigoscode.protection.quotes;

import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.rulesengine.RulesEngineClient;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/** Asks every insurer on the panel for a decision on one application. */
@Service
public class QuoteService {

    private final RulesEngineClient rulesEngine;
    private final List<Insurer> insurers;

    public QuoteService(RulesEngineClient rulesEngine, PlatformProperties properties) {
        this.rulesEngine = rulesEngine;
        this.insurers = properties.insurers();
    }

    public List<Decision> decide(Application application) {
        int age = application.applicant().ageOn(LocalDate.now());

        List<Decision> decisions = new ArrayList<>();
        for (Insurer insurer : insurers) {
            decisions.add(rulesEngine.decide(insurer, application, age));
        }
        return decisions;
    }
}
