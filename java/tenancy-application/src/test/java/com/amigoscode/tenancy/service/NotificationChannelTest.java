package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ApplicationStatus;
import com.amigoscode.tenancy.domain.NotificationChannel;
import com.amigoscode.tenancy.domain.ReferencingOutcome;
import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.domain.Tenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.amigoscode.tenancy.fixture.Applications.draft;
import static com.amigoscode.tenancy.fixture.Details.standard;
import static com.amigoscode.tenancy.fixture.Tenants.priya;
import static com.amigoscode.tenancy.fixture.Tenants.tom;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Part 4.
 */
class NotificationChannelTest extends ServiceTestSupport {

    private RecordingSmsSender sms;
    private RecordingNotifier push;
    private ApplicationService allChannels;

    @BeforeEach
    void setUpChannels() {
        sms = new RecordingSmsSender();
        push = new RecordingNotifier(NotificationChannel.APP_PUSH);
        allChannels = new ApplicationService(clockOn(TODAY), List.of(emailSender, sms, push), referencingService);
    }

    private static Tenant priyaBySms() {
        return priya().withMobileNumber("+447700900123").withPreferredChannel(NotificationChannel.SMS);
    }

    private void submitForEveryone(final TenancyApplication application) {
        for (Tenant tenant : application.tenants()) {
            allChannels.submitReferencingDetails(application, tenant.id(), standard());
        }
    }

    @Test
    void defaultsToEmailWhenNoPreferenceIsGiven() {
        assertThat(priya().preferredChannel()).isEqualTo(NotificationChannel.EMAIL);
        assertThat(priya().withPreferredChannel(null).preferredChannel()).isEqualTo(NotificationChannel.EMAIL);
    }

    @Test
    void sendsEveryMessageThroughEachTenantsPreferredChannel() {
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN,
                priyaBySms(), tom().withPreferredChannel(NotificationChannel.APP_PUSH));

        assertThat(allChannels.sendToTenants(application)).isInstanceOf(SendResult.Sent.class);
        submitForEveryone(application);

        assertThat(sms.sent()).containsExactly("INVITE:Priya", "SIGN_TENANCY:Priya");
        assertThat(push.sent()).containsExactly("INVITE:Tom", "SIGN_TENANCY:Tom");
        assertThat(emailSender.sent()).isEmpty();
    }

    @Test
    void sendsTheUnsuccessfulMessageThroughThePreferredChannelToo() {
        referencingService.willReturn(ReferencingOutcome.FAILED);
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN, priyaBySms());

        allChannels.sendToTenants(application);
        submitForEveryone(application);

        assertThat(sms.sent()).containsExactly("INVITE:Priya", "UNSUCCESSFUL:Priya");
    }

    @Test
    void mixesChannelsAndTheDefaultOnOneApplication() {
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN,
                priya().withPreferredChannel(NotificationChannel.APP_PUSH), tom());

        allChannels.sendToTenants(application);

        assertThat(push.sent()).containsExactly("INVITE:Priya");
        assertThat(emailSender.sent("INVITE")).containsExactly("tom@example.com");
    }

    @Test
    void refusesToSendWhenATenantPrefersSmsWithoutAMobileNumber() {
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN,
                tom(), priya().withPreferredChannel(NotificationChannel.SMS));

        SendResult result = allChannels.sendToTenants(application);

        assertThat(rejected(result).problems())
                .singleElement()
                .satisfies(problem -> {
                    assertThat(problem.field()).isEqualTo("preferredChannel");
                    assertThat(problem.message()).contains("Priya", "mobile number");
                });
        assertThat(application.status()).isEqualTo(ApplicationStatus.DRAFT);
        assertThat(emailSender.sent()).isEmpty();
        assertThat(sms.sent()).isEmpty();
    }

    @Test
    void refusesToSendWhenTheMobileNumberIsNotInInternationalFormat() {
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN,
                priya().withMobileNumber("07700 900123").withPreferredChannel(NotificationChannel.SMS));

        SendResult result = allChannels.sendToTenants(application);

        assertThat(rejected(result).problems()).extracting(Problem::field).containsExactly("preferredChannel");
    }

    @Test
    void refusesToSendWhenThePreferredChannelIsNotConfigured() {
        TenancyApplication application = draft(DEPOSIT_PAID, MOVE_IN,
                priya().withPreferredChannel(NotificationChannel.APP_PUSH));

        SendResult result = service.sendToTenants(application); // email only

        assertThat(rejected(result).problems())
                .singleElement()
                .extracting(Problem::field)
                .isEqualTo("preferredChannel");
        assertThat(emailSender.sent()).isEmpty();
    }

    @Test
    void refusesTwoNotifiersForTheSameChannel() {
        RecordingNotifier anotherSms = new RecordingNotifier(NotificationChannel.SMS);

        assertThatThrownBy(() -> new ApplicationService(clockOn(TODAY), List.of(emailSender, sms, anotherSms), referencingService))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SMS");
    }
}
