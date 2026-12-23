package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationLockedException;
import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.ReferencingOutcome;
import com.amigoscode.tenancy.domain.TenancyApplication;
import org.junit.jupiter.api.Test;

import static com.amigoscode.tenancy.fixture.Details.earning;
import static com.amigoscode.tenancy.fixture.Details.standard;
import static com.amigoscode.tenancy.fixture.Tenants.priya;
import static com.amigoscode.tenancy.fixture.Tenants.tom;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Part 3, options A and B together: after referencing has run, an exact duplicate is ignored (A) and
 * a change is refused (B).
 */
class RepeatedSubmissionTest extends ServiceTestSupport {

    private TenancyApplication referencedApplication() {
        TenancyApplication application = sentApplication(priya(), tom());
        service.submitReferencingDetails(application, idOf(application, 0), standard());
        service.submitReferencingDetails(application, idOf(application, 1), standard());
        assertThat(application.status()).isEqualTo(ApplicationStatus.REFERENCED);
        return application;
    }

    @Test
    void ignoresAnExactDuplicateAfterReferencing() {
        TenancyApplication application = referencedApplication();

        service.submitReferencingDetails(application, idOf(application, 1), standard());

        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(emailSender.sent("SIGN_TENANCY")).containsExactly("priya@example.com", "tom@example.com");
    }

    @Test
    void ignoresADuplicateFromATenantWhoDidNotTriggerReferencing() {
        TenancyApplication application = referencedApplication();

        service.submitReferencingDetails(application, idOf(application, 0), standard());

        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(emailSender.sent("SIGN_TENANCY")).containsExactly("priya@example.com", "tom@example.com");
    }

    @Test
    void treatsTheSameIncomeWrittenDifferentlyAsADuplicate() {
        TenancyApplication application = referencedApplication();

        service.submitReferencingDetails(application, idOf(application, 1), earning("60000.00"));

        assertThat(referencingService.calls()).isEqualTo(1);
    }

    @Test
    void doesNotResendUnsuccessfulOnADuplicate() {
        referencingService.willReturn(ReferencingOutcome.FAILED);
        TenancyApplication application = referencedApplication();

        service.submitReferencingDetails(application, idOf(application, 1), standard());
        service.submitReferencingDetails(application, idOf(application, 1), standard());

        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(emailSender.sent("UNSUCCESSFUL")).containsExactly("priya@example.com", "tom@example.com");
    }

    @Test
    void refusesChangedDetailsAfterReferencing() {
        TenancyApplication application = referencedApplication();

        assertThatThrownBy(() -> service.submitReferencingDetails(application, idOf(application, 1), earning("75000")))
                .isInstanceOf(ApplicationLockedException.class)
                .hasMessageContaining("Referencing has already run");

        assertThat(application.tenants().get(1).referencingDetails()).isEqualTo(standard());
        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(emailSender.sent("SIGN_TENANCY")).hasSize(2);
    }

    @Test
    void staysReferencedWhenAnOutcomeMessageFailsSoARetryDoesNotRunReferencingAgain() {
        TenancyApplication application = sentApplication(priya(), tom());
        emailSender.failOutcomeFor("tom@example.com");
        service.submitReferencingDetails(application, idOf(application, 0), standard());

        assertThatThrownBy(() -> service.submitReferencingDetails(application, idOf(application, 1), standard()))
                .hasMessageContaining("Email provider unavailable");
        assertThat(application.status()).isEqualTo(ApplicationStatus.REFERENCED);

        service.submitReferencingDetails(application, idOf(application, 1), standard());

        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(emailSender.sent("SIGN_TENANCY")).containsExactly("priya@example.com");
    }
}
