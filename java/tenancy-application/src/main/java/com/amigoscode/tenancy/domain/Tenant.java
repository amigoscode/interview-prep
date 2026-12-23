package com.amigoscode.tenancy.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * A person who will live in the property and sign the tenancy.
 * <p>
 * {@code mobileNumber} and {@code referencingDetails} may be null. {@code preferredChannel} is never
 * null: no preference means EMAIL.
 */
public record Tenant(
        TenantId id,
        String name,
        String email,
        LocalDate dateOfBirth,
        String mobileNumber,
        NotificationChannel preferredChannel,
        ReferencingDetails referencingDetails
) {
    public Tenant {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(dateOfBirth, "dateOfBirth");
        preferredChannel = preferredChannel == null ? NotificationChannel.EMAIL : preferredChannel;
    }

    public static Tenant of(final String name, final String email, final LocalDate dateOfBirth) {
        return new Tenant(TenantId.random(), name, email, dateOfBirth, null, null, null);
    }

    public Tenant withMobileNumber(final String mobileNumber) {
        return new Tenant(id, name, email, dateOfBirth, mobileNumber, preferredChannel, referencingDetails);
    }

    public Tenant withPreferredChannel(final NotificationChannel channel) {
        return new Tenant(id, name, email, dateOfBirth, mobileNumber, channel, referencingDetails);
    }

    public Tenant withReferencingDetails(final ReferencingDetails details) {
        return new Tenant(id, name, email, dateOfBirth, mobileNumber, preferredChannel, details);
    }

    public boolean hasReferencingDetails() {
        return referencingDetails != null;
    }
}
