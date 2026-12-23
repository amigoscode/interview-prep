package com.amigoscode.tenancy.port;

import com.amigoscode.tenancy.domain.NotificationChannel;
import com.amigoscode.tenancy.domain.Tenant;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * SMS. Needs a mobile number in international format, for example +447700900123.
 */
public interface SmsSender extends TenantNotifier {

    Pattern MOBILE_NUMBER = Pattern.compile("^\\+[1-9][0-9]{7,14}$");

    @Override
    default NotificationChannel channel() {
        return NotificationChannel.SMS;
    }

    @Override
    default Optional<String> unreachableReason(final Tenant tenant) {
        if (tenant.mobileNumber() == null || !MOBILE_NUMBER.matcher(tenant.mobileNumber()).matches()) {
            return Optional.of(tenant.name() + " prefers SMS but has no valid mobile number, for example +447700900123.");
        }
        return Optional.empty();
    }
}
