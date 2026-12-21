package com.amigoscode.protection.quotes.rulesengine;

import com.amigoscode.protection.quotes.domain.Applicant;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.Outcome;
import com.amigoscode.protection.quotes.domain.UnderwritingEngine;
import com.amigoscode.protection.quotes.domain.UnderwritingUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Adapter: the {@link UnderwritingEngine} port over HTTP to the Underwriting Rules Engine.
 * HTTP failures stop here: the domain only ever sees {@link UnderwritingUnavailableException}.
 */
@Component
public class RulesEngineClient implements UnderwritingEngine {

    private final RestClient restClient;

    public RulesEngineClient(RestClient.Builder builder, @Value("${rules-engine.base-url}") String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    @Override
    public Decision decide(Insurer insurer, Application application, int age) {
        Applicant applicant = application.applicant();
        DecisionRequest request = new DecisionRequest(
                insurer.id(),
                age,
                applicant.smoker(),
                applicant.heightCm(),
                applicant.weightKg(),
                application.cover().type().name(),
                application.cover().sumAssured(),
                application.cover().termYears(),
                application.disclosures());

        DecisionResponse response;
        try {
            response = restClient.post()
                    .uri("/decisions")
                    .body(request)
                    .retrieve()
                    .body(DecisionResponse.class);
        } catch (RestClientException e) {
            throw new UnderwritingUnavailableException("rules engine call for " + insurer.id() + " failed", e);
        }

        return new Decision(
                insurer,
                Outcome.valueOf(response.outcome()),
                response.loadingPercent(),
                response.standardMonthlyPremium(),
                response.reasons());
    }
}
