package com.amigoscode.tenancy.port;

import com.amigoscode.tenancy.domain.Tenant;

/**
 * Sends the three messages a tenant receives. The real implementation calls the email provider.
 */
public interface EmailSender {

    /** A link to the form where the tenant enters their referencing details. */
    void sendInvite(Tenant tenant);

    /** Referencing passed: a link to review and sign the tenancy agreement. */
    void sendSignTenancy(Tenant tenant);

    /** Referencing failed: the application cannot go ahead. */
    void sendUnsuccessful(Tenant tenant);
}
