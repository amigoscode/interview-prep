package com.amigoscode.interview.flight;

import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * Parse, delegate, respond. An infeasible flight is still a {@code 200}: the request was understood
 * and answered, and "no" is the answer. Bad input is a {@code 400} (see ApiExceptionHandler).
 */
@RestController
@RequestMapping("/api/flights")
public class FlightPlanController {

    private static final Logger log = LoggerFactory.getLogger(FlightPlanController.class);

    private final FeasibilityService feasibilityService;
    private final FeedbackMessages feedbackMessages;

    public FlightPlanController(FeasibilityService feasibilityService, FeedbackMessages feedbackMessages) {
        this.feasibilityService = feasibilityService;
        this.feedbackMessages = feedbackMessages;
    }

    @PostMapping("/feasibility")
    public FeasibilityResponse assess(@Valid @RequestBody FlightPlanRequest request, Locale locale) {
        log.info("Assessing flight {}", request.flightNumber());
        FeasibilityAssessment assessment = feasibilityService.assess(request.toFlightPlan());
        log.debug("Flight {} feasible={} violations={}", request.flightNumber(), assessment.feasible(),
                assessment.violations());
        return feedbackMessages.toResponse(assessment, locale);
    }

}
