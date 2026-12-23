package com.amigoscode.tenancy.domain;

/**
 * DRAFT: the agent is still adding tenants.
 * SENT: tenants have been invited and are submitting their details.
 * REFERENCED: referencing has run and every tenant has been told the outcome. Nothing changes after this.
 */
public enum ApplicationStatus {
    DRAFT,
    SENT,
    REFERENCED;

    public boolean canMoveTo(final ApplicationStatus next) {
        return switch (this) {
            case DRAFT -> next == SENT;
            case SENT -> next == REFERENCED;
            case REFERENCED -> false;
        };
    }
}
