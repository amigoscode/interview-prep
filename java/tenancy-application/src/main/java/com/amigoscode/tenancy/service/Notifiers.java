package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.NotificationChannel;
import com.amigoscode.tenancy.domain.Tenant;
import com.amigoscode.tenancy.port.TenantNotifier;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The configured notifiers, one per channel, and the lookup from a tenant to theirs.
 */
final class Notifiers {

    private final Map<NotificationChannel, TenantNotifier> byChannel;

    Notifiers(final Collection<? extends TenantNotifier> notifiers) {
        Objects.requireNonNull(notifiers, "notifiers");
        final Map<NotificationChannel, TenantNotifier> map = new EnumMap<>(NotificationChannel.class);
        for (TenantNotifier notifier : notifiers) {
            Objects.requireNonNull(notifier, "notifier");
            if (map.putIfAbsent(notifier.channel(), notifier) != null) {
                throw new IllegalArgumentException("More than one notifier for channel " + notifier.channel());
            }
        }
        if (map.isEmpty()) {
            throw new IllegalArgumentException("At least one notifier is required");
        }
        this.byChannel = Collections.unmodifiableMap(map);
    }

    /**
     * A problem if the tenant's preferred channel is not configured or cannot reach them.
     */
    Optional<Problem> checkReachable(final Tenant tenant) {
        final TenantNotifier notifier = byChannel.get(tenant.preferredChannel());
        if (notifier == null) {
            return Optional.of(new Problem("preferredChannel",
                    tenant.name() + " prefers " + tenant.preferredChannel() + ", which is not available."));
        }
        return notifier.unreachableReason(tenant).map(reason -> new Problem("preferredChannel", reason));
    }

    TenantNotifier forTenant(final Tenant tenant) {
        final TenantNotifier notifier = byChannel.get(tenant.preferredChannel());
        if (notifier == null) {
            throw new IllegalStateException("No notifier configured for " + tenant.preferredChannel());
        }
        return notifier;
    }
}
