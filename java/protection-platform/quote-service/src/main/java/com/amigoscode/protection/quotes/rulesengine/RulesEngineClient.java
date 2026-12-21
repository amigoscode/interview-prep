package com.amigoscode.protection.quotes.rulesengine;

import com.amigoscode.protection.quotes.domain.Applicant;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.Outcome;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the Underwriting Rules Engine over HTTP. */
@Component
public class RulesEngineClient {

    private final RestClient restClient;

    public RulesEngineClient(RestClient.Builder builder, @Value("${rules-engine.base-url}") String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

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

        DecisionResponse response = restClient.post()
                .uri("/decisions")
                .body(request)
                .retrieve()
                .body(DecisionResponse.class);

        return new Decision(
                insurer,
                Outcome.valueOf(response.outcome()),
                response.loadingPercent(),
                response.standardMonthlyPremium(),
                response.reasons());
    }
}
