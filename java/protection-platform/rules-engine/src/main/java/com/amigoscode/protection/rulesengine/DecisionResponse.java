package com.amigoscode.protection.rulesengine;

import java.math.BigDecimal;
import java.util.List;

/**
 * The insurer's decision.
 *
 * <ul>
 *   <li>{@code ACCEPT}: insurable. The customer pays {@code standardMonthlyPremium} plus
 *       {@code loadingPercent} percent of it.
 *   <li>{@code REFER}: an underwriter has to look at medical evidence first.
 *       {@code standardMonthlyPremium} is the price if the evidence comes back clean.
 *   <li>{@code POSTPONE}: not now, maybe later. No price.
 *   <li>{@code DECLINE}: no cover. No price.
 * </ul>
 */
public record DecisionResponse(
        String insurerId,
        Outcome outcome,
        int loadingPercent,
        BigDecimal standardMonthlyPremium,
        List<String> reasons) {

    public enum Outcome { ACCEPT, REFER, POSTPONE, DECLINE }
}
