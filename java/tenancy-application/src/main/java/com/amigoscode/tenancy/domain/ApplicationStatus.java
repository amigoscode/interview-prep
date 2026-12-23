package com.amigoscode.tenancy.domain;

public enum ApplicationStatus {
    DRAFT,
    SENT;

    public boolean canMoveTo(final ApplicationStatus next) {
        return this == DRAFT && next == SENT;
    }
}
