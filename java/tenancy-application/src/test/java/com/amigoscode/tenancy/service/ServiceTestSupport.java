package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.domain.Tenant;
import com.amigoscode.tenancy.domain.TenantId;
import org.junit.jupiter.api.BeforeEach;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static com.amigoscode.tenancy.fixture.Applications.draft;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The clock, the test doubles and the service under test, shared by every service test class.
 */
abstract class ServiceTestSupport {

    static final LocalDate TODAY = LocalDate.of(2026, 6, 1);
    static final LocalDate DEPOSIT_PAID = LocalDate.of(2026, 5, 25);
    static final LocalDate MOVE_IN = LocalDate.of(2026, 7, 1);

    RecordingEmailSender emailSender;
    StubReferencingService referencingService;
    ApplicationService service;

    @BeforeEach
    void setUpService() {
        emailSender = new RecordingEmailSender();
        referencingService = new StubReferencingService();
        service = serviceOn(TODAY);
    }

    static Clock clockOn(final LocalDate today) {
        return Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
    }

    ApplicationService serviceOn(final LocalDate today) {
        return new ApplicationService(clockOn(today), emailSender, referencingService);
    }

    TenancyApplication sentApplication(final Tenant... tenants) {
        final TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN, tenants);
        assertThat(service.sendToTenants(application)).isInstanceOf(SendResult.Sent.class);
        return application;
    }

    static TenantId idOf(final TenancyApplication application, final int index) {
        return application.tenants().get(index).id();
    }

    static SendResult.Rejected rejected(final SendResult result) {
        assertThat(result).isInstanceOf(SendResult.Rejected.class);
        return (SendResult.Rejected) result;
    }
}
