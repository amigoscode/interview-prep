package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationLockedException;
import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.ReferencingDetails;
import com.amigoscode.tenancy.domain.ReferencingOutcome;
import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.domain.Tenant;
import com.amigoscode.tenancy.domain.TenantId;
import com.amigoscode.tenancy.port.EmailSender;
import com.amigoscode.tenancy.port.ReferencingService;
import com.amigoscode.tenancy.port.TenantNotifier;

import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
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

    /**
     * Deliberately loose: something, @, something, a dot, something, with no spaces and one @. The real
     * check that an address works is the invite itself arriving.
     */
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final Clock clock;
    private final Notifiers notifiers;
    private final ReferencingService referencingService;

    /**
     * Email only, as before notification channels existed.
     */
    public ApplicationService(final Clock clock,
                              final EmailSender emailSender,
                              final ReferencingService referencingService) {
        this(clock, List.of(Objects.requireNonNull(emailSender, "emailSender")), referencingService);
    }

    /**
     * One notifier per channel the business supports.
     */
    public ApplicationService(final Clock clock,
                              final Collection<? extends TenantNotifier> notifiers,
                              final ReferencingService referencingService) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.notifiers = new Notifiers(notifiers);
        this.referencingService = Objects.requireNonNull(referencingService, "referencingService");
    }

    /**
     * Sends the application to every tenant so they can complete referencing.
     * <p>
     * The application can only be sent when:
     * <ul>
     *     <li>it is still a DRAFT</li>
     *     <li>it has at least one tenant</li>
     *     <li>the holding deposit was paid no more than 15 days ago (day 15 is still allowed), and not in
     *     the future</li>
     *     <li>every tenant has a valid email address, not shared with another tenant</li>
     *     <li>every tenant is at least 18 on the move-in date</li>
     *     <li>every tenant's preferred channel is available and can reach them</li>
     * </ul>
     * Every problem found is reported, not just the first. On success each tenant gets an invite
     * through their preferred channel and the application moves to SENT.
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
            notifiers.checkReachable(tenant).ifPresent(problems::add);
        }

        if (!problems.isEmpty()) {
            return new SendResult.Rejected(problems);
        }

        application.markAsSent();
        for (Tenant tenant : application.tenants()) {
            notifiers.forTenant(tenant).sendInvite(tenant);
        }
        return new SendResult.Sent();
    }

    /**
     * Records a tenant's referencing details (annual income, employer, previous address and, when their
     * income needs one, a guarantor).
     * <p>
     * Referencing runs once, when every tenant on the application is ready. A passed referencing sends
     * every tenant the "sign your tenancy" message; a failed one sends every tenant "unsuccessful".
     * <p>
     * After referencing has run, an exact repeat of a tenant's details is ignored: nothing runs again
     * and nothing is resent. Different details are refused with {@link ApplicationLockedException}.
     *
     * @throws IllegalStateException     if the application has not been sent
     * @throws IllegalArgumentException  if the tenant is not on the application
     * @throws ApplicationLockedException if referencing has run and the details differ from what is held
     */
    public void submitReferencingDetails(final TenancyApplication application,
                                         final TenantId tenantId,
                                         final ReferencingDetails details) {
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(details, "details");

        if (application.status() == ApplicationStatus.REFERENCED) {
            if (application.hasSameDetails(tenantId, details)) {
                return; // a duplicate: referencing already ran and everyone was told
            }
            throw new ApplicationLockedException(
                    "Referencing has already run for " + application.propertyReference()
                            + ". Details can no longer be changed.");
        }

        application.recordReferencingDetails(tenantId, details);
        runReferencingIfReady(application);
    }

    /**
     * Removes a tenant who has pulled out. If everyone left is ready, referencing runs straight away.
     *
     * @throws IllegalStateException      if this is the last tenant of a sent application
     * @throws ApplicationLockedException if referencing has already run
     */
    public void removeTenant(final TenancyApplication application, final TenantId tenantId) {
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(tenantId, "tenantId");

        application.removeTenant(tenantId);
        runReferencingIfReady(application);
    }

    private void runReferencingIfReady(final TenancyApplication application) {
        if (!application.isReadyForReferencing()) {
            return;
        }
        final ReferencingOutcome outcome = referencingService.runReferencing(application);
        // Record the outcome before notifying: if a message fails, a retry cannot run referencing again.
        application.markAsReferenced(outcome);
        notifyOutcome(application, outcome);
    }

    private void notifyOutcome(final TenancyApplication application, final ReferencingOutcome outcome) {
        for (Tenant tenant : application.tenants()) {
            final TenantNotifier notifier = notifiers.forTenant(tenant);
            switch (outcome) {
                case PASSED -> notifier.sendSignTenancy(tenant);
                case FAILED -> notifier.sendUnsuccessful(tenant);
            }
        }
    }

    private Optional<Problem> checkHoldingDeposit(final TenancyApplication application) {
        final LocalDate today = LocalDate.now(clock);
        final long daysSincePaid = ChronoUnit.DAYS.between(application.holdingDepositPaidOn(), today);

        if (daysSincePaid < 0) {
            return Optional.of(new Problem("holdingDepositPaidOn",
                    "The holding deposit date " + application.holdingDepositPaidOn() + " is in the future."));
        }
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
        final int ageAtMoveIn = Period.between(tenant.dateOfBirth(), moveInDate).getYears();

        if (ageAtMoveIn < MINIMUM_TENANT_AGE) {
            return Optional.of(new Problem("dateOfBirth",
                    tenant.name() + " is " + ageAtMoveIn + " on the move-in date. Every tenant must be at least "
                            + MINIMUM_TENANT_AGE + "."));
        }
        return Optional.empty();
    }
}
