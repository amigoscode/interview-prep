package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.NotificationChannel;
import com.amigoscode.tenancy.domain.Tenant;
import com.amigoscode.tenancy.port.TenantNotifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Any channel. Records every message as "TYPE:name", in the order sent.
 */
public class RecordingNotifier implements TenantNotifier {

    private final NotificationChannel channel;
    private final List<String> sent = new ArrayList<>();

    public RecordingNotifier(final NotificationChannel channel) {
        this.channel = channel;
    }

    @Override
    public NotificationChannel channel() {
        return channel;
    }

    @Override
    public void sendInvite(final Tenant tenant) {
        sent.add("INVITE:" + tenant.name());
    }

    @Override
    public void sendSignTenancy(final Tenant tenant) {
        sent.add("SIGN_TENANCY:" + tenant.name());
    }

    @Override
    public void sendUnsuccessful(final Tenant tenant) {
        sent.add("UNSUCCESSFUL:" + tenant.name());
    }

    public List<String> sent() {
        return sent;
    }
}
