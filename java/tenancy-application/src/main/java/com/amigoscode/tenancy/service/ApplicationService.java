package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.ReferencingDetails;
import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.domain.Tenant;
import com.amigoscode.tenancy.domain.TenantId;
import com.amigoscode.tenancy.port.EmailSender;
import com.amigoscode.tenancy.port.ReferencingOutcome;
import com.amigoscode.tenancy.port.ReferencingService;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

public class ApplicationService {

    static final int HOLDING_DEPOSIT_VALID_DAYS = 15;
    static final int MINIMUM_TENANT_AGE = 18;
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9.]+@[A-Za-z0-9]+\\.[a-z]{2,3}$");

    private final Clock clock;
    private final EmailSender emailSender;
    private final ReferencingService referencingService;

    public ApplicationService(final Clock clock,
                              final EmailSender emailSender,
                              final ReferencingService referencingService) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.emailSender = Objects.requireNonNull(emailSender, "emailSender");
        this.referencingService = Objects.requireNonNull(referencingService, "referencingService");
    }

    /**
     * Sends the application to every tenant so they can complete referencing.
     * <p>
     * The application can only be sent when:
     * <ul>
     *     <li>it is still a DRAFT</li>
     *     <li>it has at least one tenant</li>
     *     <li>the holding deposit was paid no more than 15 days ago (day 15 is still allowed)</li>
     *     <li>every tenant has a valid email address, not shared with another tenant</li>
     *     <li>every tenant is at least 18 on the move-in date</li>
     * </ul>
     * Every problem found is reported, not just the first. On success each tenant gets an invite
     * and the application moves to SENT.
     */
    public SendResult sendToTenants(final TenancyApplication application) {
        Objects.requireNonNull(application, "application");

        if (!application.status().canMoveTo(ApplicationStatus.SENT)) {
            return SendResult.rejected("status",
                    "Only a DRAFT application can be sent, this one is " + application.status() + ".");
        }

        final List<Problem> problems = new ArrayList<>();

        checkHoldingDeposit(application).ifPresent(problems::add);

        if (application.tenants().isEmpty()) {
            problems.add(new Problem("tenants", "Add at least one tenant before sending the application."));
        }

        final Set<String> emailsSeen = new HashSet<>();
        for (Tenant tenant : application.tenants()) {
            checkEmail(tenant).ifPresent(problems::add);
            if (tenant.email() != null && !emailsSeen.add(tenant.email().toLowerCase(Locale.ROOT))) {
                problems.add(new Problem("email",
                        tenant.name() + " uses an email address that another tenant already uses."));
            }
            checkAge(tenant, application.moveInDate()).ifPresent(problems::add);
        }

        if (!problems.isEmpty()) {
            return new SendResult.Rejected(problems);
        }

        application.markAsSent();
        application.tenants().forEach(emailSender::sendInvite);
        return new SendResult.Sent();
    }

    /**
     * Records a tenant's referencing details (annual income, employer and previous address).
     * <p>
     * Referencing runs once every tenant on the application has provided their details. A passed
     * referencing sends every tenant the "sign your tenancy" message; a failed one sends every
     * tenant the "unsuccessful" message.
     */
    public void submitReferencingDetails(final TenancyApplication application,
                                         final TenantId tenantId,
                                         final ReferencingDetails details) {
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(details, "details");

        final Tenant tenant = application.tenant(tenantId);
        application.replaceTenant(tenant.withReferencingDetails(details));

        final ReferencingOutcome outcome = referencingService.runReferencing(application);
        notifyOutcome(application, outcome);
    }

    private void notifyOutcome(final TenancyApplication application, final ReferencingOutcome outcome) {
        for (Tenant tenant : application.tenants()) {
            switch (outcome) {
                case PASSED -> emailSender.sendSignTenancy(tenant);
                case FAILED -> emailSender.sendUnsuccessful(tenant);
            }
        }
    }

    private Optional<Problem> checkHoldingDeposit(final TenancyApplication application) {
        final LocalDate today = LocalDate.now(clock);
        final int daysSincePaid = today.getDayOfYear() - application.holdingDepositPaidOn().getDayOfYear();

        if (daysSincePaid > HOLDING_DEPOSIT_VALID_DAYS) {
            return Optional.of(new Problem("holdingDepositPaidOn",
                    "The holding deposit was paid " + daysSincePaid + " days ago. An application must be sent within "
                            + HOLDING_DEPOSIT_VALID_DAYS + " days of the deposit."));
        }
        return Optional.empty();
    }

    private Optional<Problem> checkEmail(final Tenant tenant) {
        final String email = tenant.email();
        if (email == null || !EMAIL.matcher(email).matches()) {
            return Optional.of(new Problem("email", tenant.name() + " does not have a valid email address."));
        }
        return Optional.empty();
    }

    private Optional<Problem> checkAge(final Tenant tenant, final LocalDate moveInDate) {
        final int ageAtMoveIn = moveInDate.getYear() - tenant.dateOfBirth().getYear();

        if (ageAtMoveIn < MINIMUM_TENANT_AGE) {
            return Optional.of(new Problem("dateOfBirth",
                    tenant.name() + " is " + ageAtMoveIn + " on the move-in date. Every tenant must be at least "
                            + MINIMUM_TENANT_AGE + "."));
        }
        return Optional.empty();
    }
}
