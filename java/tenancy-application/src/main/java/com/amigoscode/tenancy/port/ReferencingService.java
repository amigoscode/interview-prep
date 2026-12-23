package com.amigoscode.tenancy.port;

import com.amigoscode.tenancy.domain.ReferencingOutcome;
import com.amigoscode.tenancy.domain.TenancyApplication;

/**
 * The external referencing agency. It checks every tenant on the application (income, employer,
 * previous landlord) and returns one outcome for the whole application. Each call is billed.
 */
public interface ReferencingService {

    ReferencingOutcome runReferencing(TenancyApplication application);
}
