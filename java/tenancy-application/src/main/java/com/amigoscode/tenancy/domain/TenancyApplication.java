package com.amigoscode.tenancy.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * An application to rent one property. The letting agent creates it, adds the tenants while it is a
 * DRAFT, then sends it to the tenants so each of them can complete referencing. Once every tenant is
 * ready, referencing runs once and the application becomes REFERENCED, after which it cannot change.
 */
public class TenancyApplication {

    /** A tenant earning less than this many times their share of the monthly rent needs a guarantor. */
    public static final int INCOME_MULTIPLE_OF_RENT = 30;

    private final String propertyReference;
    private final BigDecimal monthlyRent;
    private final LocalDate holdingDepositPaidOn;
    private final LocalDate moveInDate;
    private final List<Tenant> tenants = new ArrayList<>();
    private ApplicationStatus status = ApplicationStatus.DRAFT;
    private ReferencingOutcome referencingOutcome;

    public TenancyApplication(final String propertyReference,
                              final BigDecimal monthlyRent,
                              final LocalDate holdingDepositPaidOn,
                              final LocalDate moveInDate) {
        this.propertyReference = Objects.requireNonNull(propertyReference, "propertyReference");
        this.monthlyRent = Objects.requireNonNull(monthlyRent, "monthlyRent");
        this.holdingDepositPaidOn = Objects.requireNonNull(holdingDepositPaidOn, "holdingDepositPaidOn");
        this.moveInDate = Objects.requireNonNull(moveInDate, "moveInDate");
        if (monthlyRent.signum() <= 0) {
            throw new IllegalArgumentException("Monthly rent must be positive");
        }
    }

    public void addTenant(final Tenant tenant) {
        Objects.requireNonNull(tenant, "tenant");
        if (status != ApplicationStatus.DRAFT) {
            throw new IllegalStateException("Tenants can only be added to a DRAFT application, this one is " + status);
        }
        tenants.add(tenant);
    }

    public Tenant tenant(final TenantId id) {
        Objects.requireNonNull(id, "id");
        return tenants.stream()
                .filter(t -> t.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No tenant " + id.value() + " on this application"));
    }

    /**
     * Stores a tenant's referencing details. Allowed only while the application is SENT; a tenant may
     * correct their details any number of times until referencing has run.
     */
    public void recordReferencingDetails(final TenantId id, final ReferencingDetails details) {
        Objects.requireNonNull(details, "details");
        requireNotReferenced("change referencing details");
        if (status != ApplicationStatus.SENT) {
            throw new IllegalStateException(
                    "Referencing details can only be submitted once the application is SENT, this one is " + status);
        }
        replace(tenant(id).withReferencingDetails(details));
    }

    /**
     * True when the tenant already holds exactly these details. Used to recognise a duplicate
     * submission after referencing has run.
     */
    public boolean hasSameDetails(final TenantId id, final ReferencingDetails details) {
        return Objects.equals(tenant(id).referencingDetails(), details);
    }

    /**
     * Removes a tenant who has pulled out. The last tenant of a SENT application cannot be removed
     * (withdraw the application instead), and nobody can be removed once referencing has run.
     */
    public void removeTenant(final TenantId id) {
        final Tenant tenant = tenant(id);
        requireNotReferenced("remove a tenant");
        if (status == ApplicationStatus.SENT && tenants.size() == 1) {
            throw new IllegalStateException(
                    "Cannot remove the last tenant of a sent application. Withdraw the application instead.");
        }
        tenants.remove(tenant);
    }

    /**
     * Each tenant's share of the monthly rent, split equally and rounded half up to the penny.
     */
    public BigDecimal rentShare() {
        if (tenants.isEmpty()) {
            return monthlyRent;
        }
        return monthlyRent.divide(BigDecimal.valueOf(tenants.size()), 2, RoundingMode.HALF_UP);
    }

    /**
     * A tenant needs a guarantor when their annual income is below 30 times their share of the
     * monthly rent. Exactly 30 times is enough. Unknown until the tenant has submitted their income.
     */
    public boolean needsGuarantor(final Tenant tenant) {
        if (!tenant.hasReferencingDetails()) {
            return false;
        }
        final BigDecimal minimumIncome = rentShare().multiply(BigDecimal.valueOf(INCOME_MULTIPLE_OF_RENT));
        return tenant.referencingDetails().annualIncome().compareTo(minimumIncome) < 0;
    }

    /**
     * Ready when the application is SENT and every tenant has submitted their details, including a
     * guarantor where their income needs one.
     */
    public boolean isReadyForReferencing() {
        return status == ApplicationStatus.SENT
                && !tenants.isEmpty()
                && tenants.stream().allMatch(this::isReady);
    }

    private boolean isReady(final Tenant tenant) {
        return tenant.hasReferencingDetails()
                && (!needsGuarantor(tenant) || tenant.referencingDetails().hasGuarantor());
    }

    public void markAsSent() {
        moveTo(ApplicationStatus.SENT);
    }

    public void markAsReferenced(final ReferencingOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        moveTo(ApplicationStatus.REFERENCED);
        this.referencingOutcome = outcome;
    }

    private void requireNotReferenced(final String action) {
        if (status == ApplicationStatus.REFERENCED) {
            throw new ApplicationLockedException(
                    "Cannot " + action + ": referencing has already run for " + propertyReference + ".");
        }
    }

    private void replace(final Tenant updated) {
        final Tenant current = tenant(updated.id());
        tenants.set(tenants.indexOf(current), updated);
    }

    private void moveTo(final ApplicationStatus next) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("Cannot move an application from " + status + " to " + next);
        }
        status = next;
    }

    public List<Tenant> tenants() {
        return Collections.unmodifiableList(tenants);
    }

    public String propertyReference() {
        return propertyReference;
    }

    public BigDecimal monthlyRent() {
        return monthlyRent;
    }

    public LocalDate holdingDepositPaidOn() {
        return holdingDepositPaidOn;
    }

    public LocalDate moveInDate() {
        return moveInDate;
    }

    public ApplicationStatus status() {
        return status;
    }

    public Optional<ReferencingOutcome> referencingOutcome() {
        return Optional.ofNullable(referencingOutcome);
    }
}
