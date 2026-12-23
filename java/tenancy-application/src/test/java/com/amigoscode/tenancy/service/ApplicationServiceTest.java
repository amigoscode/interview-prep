package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.domain.Tenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static com.amigoscode.tenancy.fixture.Applications.draft;
import static com.amigoscode.tenancy.fixture.Tenants.aged;
import static com.amigoscode.tenancy.fixture.Tenants.priya;
import static com.amigoscode.tenancy.fixture.Tenants.tom;
import static org.assertj.core.api.Assertions.assertThat;

class ApplicationServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 1);
    private static final LocalDate DEPOSIT_PAID = LocalDate.of(2026, 5, 25);
    private static final LocalDate MOVE_IN = LocalDate.of(2026, 7, 1);

    private RecordingEmailSender emailSender;
    private StubReferencingService referencingService;
    private ApplicationService service;

    @BeforeEach
    void setUp() {
        emailSender = new RecordingEmailSender();
        referencingService = new StubReferencingService();
        service = serviceOn(TODAY);
    }

    private ApplicationService serviceOn(final LocalDate today) {
        final Clock clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        return new ApplicationService(clock, emailSender, referencingService);
    }

    private static SendResult.Rejected rejected(final SendResult result) {
        assertThat(result).isInstanceOf(SendResult.Rejected.class);
        return (SendResult.Rejected) result;
    }

    // ---------- Part 1: sending the application ----------

    @Nested
    class SendToTenantsTest {

        @Test
        void sendsAnInviteToEveryTenantAndMovesToSent() {
            TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN, priya(), tom());

            SendResult result = service.sendToTenants(application);

            assertThat(result).isInstanceOf(SendResult.Sent.class);
            assertThat(emailSender.sent("INVITE")).containsExactly("priya@example.com", "tom@example.com");
            assertThat(application.status()).isEqualTo(ApplicationStatus.SENT);
        }

        @ParameterizedTest(name = "deposit paid on {0}")
        @ValueSource(strings = {
                "2026-06-01", // today
                "2026-05-20", // 12 days ago
                "2026-05-17"  // exactly 15 days ago
        })
        void allowsADepositPaidInTheLast15Days(final LocalDate paidOn) {
            TenancyApplication application = draft(paidOn, MOVE_IN, priya());

            SendResult result = service.sendToTenants(application);

            assertThat(result).isInstanceOf(SendResult.Sent.class);
            assertThat(application.status()).isEqualTo(ApplicationStatus.SENT);
        }

        @ParameterizedTest(name = "deposit paid on {0}")
        @ValueSource(strings = {
                "2026-05-16", // 16 days ago
                "2026-01-10"  // months ago
        })
        void rejectsADepositPaidMoreThan15DaysAgo(final LocalDate paidOn) {
            TenancyApplication application = draft(paidOn, MOVE_IN, priya());

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("holdingDepositPaidOn");
            assertThat(application.status()).isEqualTo(ApplicationStatus.DRAFT);
            assertThat(emailSender.sent()).isEmpty();
        }

        @Test
        void allowsADepositPaidJustBeforeNewYear() {
            ApplicationService inJanuary = serviceOn(LocalDate.of(2027, 1, 5));
            TenancyApplication application = draft(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 2, 1), priya());

            SendResult result = inJanuary.sendToTenants(application);

            assertThat(result).isInstanceOf(SendResult.Sent.class);
        }

        @Test
        void rejectsADepositPaidMoreThan15DaysAgoAcrossNewYear() {
            ApplicationService inJanuary = serviceOn(LocalDate.of(2027, 1, 5));
            TenancyApplication application = draft(LocalDate.of(2026, 12, 1), LocalDate.of(2027, 2, 1), priya());

            SendResult result = inJanuary.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("holdingDepositPaidOn");
        }

        @Test
        void allowsATenantWhoTurns18OnTheMoveInDate() {
            TenancyApplication application =
                    draft(DEPOSIT_PAID, MOVE_IN, aged("Sam", "sam@example.com", MOVE_IN.minusYears(18)));

            SendResult result = service.sendToTenants(application);

            assertThat(result).isInstanceOf(SendResult.Sent.class);
        }

        @Test
        void rejectsATenantWhoIs17() {
            TenancyApplication application =
                    draft(DEPOSIT_PAID, MOVE_IN, aged("Sam", "sam@example.com", LocalDate.of(2009, 3, 1)));

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("dateOfBirth");
        }

        @Test
        void rejectsATenantWhoTurns18TheDayAfterMoveIn() {
            TenancyApplication application =
                    draft(DEPOSIT_PAID, MOVE_IN, aged("Sam", "sam@example.com", MOVE_IN.minusYears(18).plusDays(1)));

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("dateOfBirth");
            assertThat(emailSender.sent()).isEmpty();
        }

        @ParameterizedTest(name = "email = \"{0}\"")
        @NullSource
        @ValueSource(strings = {"", "no-at-sign.example.com", "two@@example.com", "has space@example.com"})
        void rejectsAnInvalidEmail(final String email) {
            TenancyApplication application =
                    draft(DEPOSIT_PAID, MOVE_IN, aged("Sam", email, LocalDate.of(1990, 1, 1)));

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("email");
        }

        @Test
        void acceptsAnEmailWithPlusAddressing() {
            TenancyApplication application =
                    draft(DEPOSIT_PAID, MOVE_IN, aged("Sam", "sam+flat@example.com", LocalDate.of(1990, 1, 1)));

            SendResult result = service.sendToTenants(application);

            assertThat(result).isInstanceOf(SendResult.Sent.class);
            assertThat(emailSender.sent("INVITE")).containsExactly("sam+flat@example.com");
        }

        @Test
        void acceptsAnEmailOnACoUkDomain() {
            TenancyApplication application =
                    draft(DEPOSIT_PAID, MOVE_IN, aged("Sam", "sam@lettings.co.uk", LocalDate.of(1990, 1, 1)));

            SendResult result = service.sendToTenants(application);

            assertThat(result).isInstanceOf(SendResult.Sent.class);
            assertThat(emailSender.sent("INVITE")).containsExactly("sam@lettings.co.uk");
        }

        @Test
        void rejectsTwoTenantsSharingAnEmailAddress() {
            Tenant first = aged("Sam", "sam@example.com", LocalDate.of(1990, 1, 1));
            Tenant second = aged("Alex", "SAM@example.com", LocalDate.of(1992, 1, 1));
            TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN, first, second);

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("email");
        }

        @Test
        void rejectsAnApplicationWithNoTenants() {
            TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN);

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("tenants");
        }

        @Test
        void rejectsAnApplicationThatWasAlreadySent() {
            TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN, priya());
            service.sendToTenants(application);

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .singleElement()
                    .extracting(Problem::field)
                    .isEqualTo("status");
            assertThat(emailSender.sent("INVITE")).containsExactly("priya@example.com");
        }

        @Test
        void reportsEveryProblemAtOnce() {
            TenancyApplication application = draft(LocalDate.of(2026, 5, 10), MOVE_IN,
                    aged("Sam", "not-an-email", LocalDate.of(2010, 1, 1)));

            SendResult result = service.sendToTenants(application);

            assertThat(rejected(result).problems())
                    .extracting(Problem::field)
                    .containsExactlyInAnyOrder("holdingDepositPaidOn", "email", "dateOfBirth");
        }
    }

    // ---------- Part 2: submitting referencing details ----------

    @Nested
    class SubmitReferencingDetailsTest {

        // The previous developer did not write any tests for this behaviour.
    }
}
