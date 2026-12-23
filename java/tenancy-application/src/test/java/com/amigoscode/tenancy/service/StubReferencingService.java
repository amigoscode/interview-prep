package com.amigoscode.tenancy.service;

import com.amigoscode.tenancy.domain.ReferencingOutcome;
import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.port.ReferencingService;

public class StubReferencingService implements ReferencingService {

    private ReferencingOutcome outcome = ReferencingOutcome.PASSED;
    private int calls;

    @Override
    public ReferencingOutcome runReferencing(final TenancyApplication application) {
        calls++;
        return outcome;
    }

    public void willReturn(final ReferencingOutcome outcome) {
        this.outcome = outcome;
    }

    /** How many times referencing was requested, and so billed. */
    public int calls() {
        return calls;
    }
}
