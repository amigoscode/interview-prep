package com.amigoscode.tenancy.fixture;

import com.amigoscode.tenancy.domain.TenancyApplication;
import com.amigoscode.tenancy.domain.Tenant;

import java.math.BigDecimal;
import java.time.LocalDate;

public final class Applications {

    public static final BigDecimal MONTHLY_RENT = new BigDecimal("1800.00");

    private Applications() {
        throw new IllegalStateException("Utility class");
    }

    public static TenancyApplication draft(final LocalDate holdingDepositPaidOn,
                                           final LocalDate moveInDate,
                                           final Tenant... tenants) {
        final TenancyApplication application =
                new TenancyApplication("FLAT-12-CANAL-ST", MONTHLY_RENT, holdingDepositPaidOn, moveInDate);
        for (Tenant tenant : tenants) {
            application.addTenant(tenant);
        }
        return application;
    }
}
