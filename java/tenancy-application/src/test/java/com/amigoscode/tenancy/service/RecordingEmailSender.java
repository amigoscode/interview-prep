package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.Tenant;
import com.amigoscode.tenancy.port.EmailSender;

import java.util.ArrayList;
import java.util.List;

/**
 * Records every message as "TYPE:email", in the order sent.
 */
public class RecordingEmailSender implements EmailSender {

    private final List<String> sent = new ArrayList<>();

    @Override
    public void sendInvite(final Tenant tenant) {
        sent.add("INVITE:" + tenant.email());
    }

    @Override
    public void sendSignTenancy(final Tenant tenant) {
        sent.add("SIGN_TENANCY:" + tenant.email());
    }

    @Override
    public void sendUnsuccessful(final Tenant tenant) {
        sent.add("UNSUCCESSFUL:" + tenant.email());
    }

    public List<String> sent() {
        return sent;
    }

    public List<String> sent(final String type) {
        return sent.stream()
                .filter(message -> message.startsWith(type + ":"))
                .map(message -> message.substring(type.length() + 1))
                .toList();
    }
}
