package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationLockedException;
import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.TenancyApplication;
import org.junit.jupiter.api.Test;

import static com.amigoscode.tenancy.fixture.Applications.draft;
import static com.amigoscode.tenancy.fixture.Details.earning;
import static com.amigoscode.tenancy.fixture.Details.standard;
import static com.amigoscode.tenancy.fixture.Tenants.priya;
import static com.amigoscode.tenancy.fixture.Tenants.sam;
import static com.amigoscode.tenancy.fixture.Tenants.tom;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Part 3, option D.
 */
class TenantDropsOutTest extends ServiceTestSupport {

    @Test
    void runsReferencingWhenTheOnlyTenantStillToSubmitIsRemoved() {
        TenancyApplication application = sentApplication(priya(), tom());
        service.submitReferencingDetails(application, idOf(application, 0), standard());

        service.removeTenant(application, idOf(application, 1));

        assertThat(application.tenants()).extracting(t -> t.name()).containsExactly("Priya");
        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(emailSender.sent("SIGN_TENANCY")).containsExactly("priya@example.com");
        assertThat(application.status()).isEqualTo(ApplicationStatus.REFERENCED);
    }

    @Test
    void waitsWhenOtherTenantsHaveStillNotSubmitted() {
        TenancyApplication application = sentApplication(priya(), tom(), sam());
        service.submitReferencingDetails(application, idOf(application, 0), standard());

        service.removeTenant(application, idOf(application, 1));

        assertThat(application.tenants()).hasSize(2);
        assertThat(referencingService.calls()).isZero();
    }

    @Test
    void refusesToRemoveTheLastTenant() {
        TenancyApplication application = sentApplication(priya());

        assertThatThrownBy(() -> service.removeTenant(application, idOf(application, 0)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("last tenant");
        assertThat(application.tenants()).hasSize(1);
    }

    @Test
    void refusesToRemoveATenantAfterReferencing() {
        TenancyApplication application = sentApplication(priya(), tom());
        service.submitReferencingDetails(application, idOf(application, 0), standard());
        service.submitReferencingDetails(application, idOf(application, 1), standard());

        assertThatThrownBy(() -> service.removeTenant(application, idOf(application, 1)))
                .isInstanceOf(ApplicationLockedException.class);
        assertThat(application.tenants()).hasSize(2);
    }

    @Test
    void aRemovalCanMeanARemainingTenantNowNeedsAGuarantor() {
        // Two tenants: share 900.00, so 30,000 is enough. Alone: share 1800.00, so it is not.
        TenancyApplication application = sentApplication(priya(), tom());
        service.submitReferencingDetails(application, idOf(application, 0), earning("30000"));

        service.removeTenant(application, idOf(application, 1));

        assertThat(application.needsGuarantor(application.tenants().get(0))).isTrue();
        assertThat(referencingService.calls()).isZero();
        assertThat(application.status()).isEqualTo(ApplicationStatus.SENT);
    }

    @Test
    void removingATenantFromADraftDoesNotRunReferencing() {
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN, priya(), tom());

        service.removeTenant(application, idOf(application, 1));

        assertThat(application.tenants()).hasSize(1);
        assertThat(referencingService.calls()).isZero();
        assertThat(application.status()).isEqualTo(ApplicationStatus.DRAFT);
    }
}
