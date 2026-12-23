package com.amigoscode.tenancy.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * An application to rent one property. The letting agent creates it, adds the tenants while it is a
 * DRAFT, then sends it to the tenants so each of them can complete referencing.
 */
public class TenancyApplication {

    private final String propertyReference;
    private final BigDecimal monthlyRent;
    private final LocalDate holdingDepositPaidOn;
    private final LocalDate moveInDate;
    private final List<Tenant> tenants = new ArrayList<>();
    private ApplicationStatus status = ApplicationStatus.DRAFT;

    public TenancyApplication(final String propertyReference,
                              final BigDecimal monthlyRent,
                              final LocalDate holdingDepositPaidOn,
                              final LocalDate moveInDate) {
        this.propertyReference = Objects.requireNonNull(propertyReference, "propertyReference");
        this.monthlyRent = Objects.requireNonNull(monthlyRent, "monthlyRent");
        this.holdingDepositPaidOn = Objects.requireNonNull(holdingDepositPaidOn, "holdingDepositPaidOn");
        this.moveInDate = Objects.requireNonNull(moveInDate, "moveInDate");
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

    public void replaceTenant(final Tenant updated) {
        Objects.requireNonNull(updated, "updated");
        final Tenant current = tenant(updated.id());
        tenants.set(tenants.indexOf(current), updated);
    }

    public void markAsSent() {
        moveTo(ApplicationStatus.SENT);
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
}
