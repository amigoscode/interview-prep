package com.amigoscode.protection.rulesengine;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * {@code POST /decisions}: one insurer's decision for one applicant.
 *
 * <ul>
 *   <li>{@code 200} with a {@link DecisionResponse}
 *   <li>{@code 400} when the request is missing the insurer, the cover type or the sum assured
 *   <li>{@code 404} for an insurer this engine does not know
 *   <li>{@code 503} when that insurer's rules are unavailable (see {@code rules-engine.unavailable-insurers})
 * </ul>
 */
@RestController
class DecisionController {

    private final UnderwritingRules rules = new UnderwritingRules();
    private final List<String> unavailableInsurers;

    DecisionController(@Value("${rules-engine.unavailable-insurers:}") List<String> unavailableInsurers) {
        this.unavailableInsurers = unavailableInsurers;
    }

    @PostMapping("/decisions")
    DecisionResponse decide(@RequestBody DecisionRequest request) {
        if (request.insurerId() == null || request.coverType() == null || request.sumAssured() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "insurerId, coverType and sumAssured are required");
        }
        Insurer insurer = Insurer.byId(request.insurerId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown insurer " + request.insurerId()));
        if (unavailableInsurers.contains(insurer.id)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, insurer.id + " rules are unavailable");
        }
        return rules.decide(insurer, request);
    }
}
