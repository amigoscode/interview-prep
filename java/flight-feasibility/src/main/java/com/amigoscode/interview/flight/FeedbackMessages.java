package com.amigoscode.interview.flight;

import com.amigoscode.interview.flight.rule.RuleViolation;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Task 13. Turns violation codes into sentences in the caller's language, from
 * {@code messages*.properties}. A new language is a new properties file; no rule changes.
 */
@Component
public class FeedbackMessages {

    private final MessageSource messageSource;

    public FeedbackMessages(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    public FeasibilityResponse toResponse(FeasibilityAssessment assessment, Locale locale) {
        return FeasibilityResponse.of(assessment.violations().stream()
                .map(violation -> new FeasibilityResponse.Violation(violation.code(), message(violation, locale)))
                .toList());
    }

    private String message(RuleViolation violation, Locale locale) {
        return messageSource.getMessage(violation.code(), violation.arguments().toArray(), locale);
    }
}
