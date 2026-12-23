package com.amigoscode.tenancy.port;

import com.amigoscode.tenancy.domain.NotificationChannel;
import com.amigoscode.tenancy.domain.Tenant;

import java.util.Optional;

/**
 * One way of reaching a tenant. There is one implementation per {@link NotificationChannel}; the
 * service picks the one matching each tenant's preference. A new channel is a new implementation,
 * registered with the service: no existing implementation changes.
 */
public interface TenantNotifier {

    NotificationChannel channel();

    /**
     * Why this channel cannot reach the tenant (for example, no mobile number for SMS), or empty if it
     * can. Checked before the application is sent, so no invite goes out to an unreachable tenant.
     */
    default Optional<String> unreachableReason(final Tenant tenant) {
        return Optional.empty();
    }

    /** A link to the form where the tenant enters their referencing details. */
    void sendInvite(Tenant tenant);

    /** Referencing passed: a link to review and sign the tenancy agreement. */
    void sendSignTenancy(Tenant tenant);

    /** Referencing failed: the application cannot go ahead. */
    void sendUnsuccessful(Tenant tenant);
}
