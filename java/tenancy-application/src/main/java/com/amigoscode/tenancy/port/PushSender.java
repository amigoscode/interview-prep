package com.amigoscode.tenancy.port;

import com.amigoscode.tenancy.domain.NotificationChannel;

/**
 * Push notification to our mobile app. The tenant's app account is found by their email address.
 */
public interface PushSender extends TenantNotifier {

    @Override
    default NotificationChannel channel() {
        return NotificationChannel.APP_PUSH;
    }
}
