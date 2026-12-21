package com.amigoscode.protection.rulesengine;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Optional;

/** The insurers that run their underwriting on this engine. Fictional. */
enum Insurer {
    NORTHWIND("northwind", "1.00", 75, Treatment.LOAD, 25),
    HARBOUR("harbour", "0.95", 0, Treatment.REFER, 25),
    BEACON("beacon", "1.10", 0, Treatment.DECLINE, 50),
    SUMMIT("summit", "0.90", 100, Treatment.LOAD, 25);

    enum Treatment { LOAD, REFER, DECLINE }

    final String id;
    final BigDecimal priceFactor;
    final int diabetesLoading;
    final Treatment diabetes;
    final int bloodPressureLoading;

    Insurer(String id, String priceFactor, int diabetesLoading, Treatment diabetes, int bloodPressureLoading) {
        this.id = id;
        this.priceFactor = new BigDecimal(priceFactor);
        this.diabetesLoading = diabetesLoading;
        this.diabetes = diabetes;
        this.bloodPressureLoading = bloodPressureLoading;
    }

    static Optional<Insurer> byId(String id) {
        return Arrays.stream(values()).filter(insurer -> insurer.id.equals(id)).findFirst();
    }
}
