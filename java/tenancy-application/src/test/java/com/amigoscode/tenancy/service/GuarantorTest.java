package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.TenancyApplication;
import org.junit.jupiter.api.Test;

import static com.amigoscode.tenancy.fixture.Details.earning;
import static com.amigoscode.tenancy.fixture.Details.guarantor;
import static com.amigoscode.tenancy.fixture.Details.standard;
import static com.amigoscode.tenancy.fixture.Tenants.priya;
import static com.amigoscode.tenancy.fixture.Tenants.tom;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Part 3, option C. Rent is 1800.00 a month. With two tenants each share is 900.00, so a tenant needs
 * an income of at least 27,000.00 (30 x 900) to go without a guarantor.
 */
class GuarantorTest extends ServiceTestSupport {

    @Test
    void waitsForAGuarantorWhenIncomeIsBelow30TimesTheRentShare() {
        TenancyApplication application = sentApplication(priya(), tom());

        service.submitReferencingDetails(application, idOf(application, 0), standard());
        service.submitReferencingDetails(application, idOf(application, 1), earning("20000"));

        assertThat(referencingService.calls()).isZero();
        assertThat(application.needsGuarantor(application.tenants().get(1))).isTrue();
        assertThat(application.status()).isEqualTo(ApplicationStatus.SENT);
    }

    @Test
    void runsReferencingOnceTheGuarantorIsAdded() {
        TenancyApplication application = sentApplication(priya(), tom());
        service.submitReferencingDetails(application, idOf(application, 0), standard());
        service.submitReferencingDetails(application, idOf(application, 1), earning("20000"));

        service.submitReferencingDetails(application, idOf(application, 1), earning("20000").withGuarantor(guarantor()));

        assertThat(referencingService.calls()).isEqualTo(1);
        assertThat(application.status()).isEqualTo(ApplicationStatus.REFERENCED);
    }

    @Test
    void doesNotNeedAGuarantorAtExactly30TimesTheShare() {
        TenancyApplication application = sentApplication(priya(), tom());

        service.submitReferencingDetails(application, idOf(application, 0), standard());
        service.submitReferencingDetails(application, idOf(application, 1), earning("27000"));

        assertThat(referencingService.calls()).isEqualTo(1);
    }

    @Test
    void needsAGuarantorOnePennyBelow30TimesTheShare() {
        TenancyApplication application = sentApplication(priya(), tom());

        service.submitReferencingDetails(application, idOf(application, 0), standard());
        service.submitReferencingDetails(application, idOf(application, 1), earning("26999.99"));

        assertThat(referencingService.calls()).isZero();
    }

    @Test
    void aSoleTenantCarriesTheWholeRent() {
        TenancyApplication application = sentApplication(priya());

        service.submitReferencingDetails(application, idOf(application, 0), earning("45000"));

        assertThat(application.rentShare()).isEqualByComparingTo("1800.00");
        assertThat(referencingService.calls()).isZero();
    }

    @Test
    void aGuarantorIsAcceptedEvenWhenNotNeeded() {
        TenancyApplication application = sentApplication(priya());

        service.submitReferencingDetails(application, idOf(application, 0), standard().withGuarantor(guarantor()));

        assertThat(referencingService.calls()).isEqualTo(1);
    }
}
