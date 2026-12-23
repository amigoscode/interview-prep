package com.amigoscode.tenancy.port;

import com.amigoscode.tenancy.domain.NotificationChannel;

/**
 * Email: the default channel. Every tenant has a validated email address, so it can always reach them.
 */
public interface EmailSender extends TenantNotifier {

    @Override
    default NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }
}
