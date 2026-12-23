package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.NotificationChannel;
import com.amigoscode.tenancy.port.SmsSender;

/**
 * Records like any channel, and inherits the real "needs a mobile number" rule from {@link SmsSender}.
 */
public class RecordingSmsSender extends RecordingNotifier implements SmsSender {

    public RecordingSmsSender() {
        super(NotificationChannel.SMS);
    }
}
