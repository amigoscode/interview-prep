package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.port.ReferencingOutcome;
import com.amigoscode.tenancy.port.ReferencingService;

public class StubReferencingService implements ReferencingService {

    private ReferencingOutcome outcome = ReferencingOutcome.PASSED;

    @Override
    public ReferencingOutcome runReferencing(final TenancyApplication application) {
        return outcome;
    }

    public void willReturn(final ReferencingOutcome outcome) {
        this.outcome = outcome;
    }
}
