package com.amigoscode.protection.quotes.domain;

import java.math.BigDecimal;

/** What the adviser is quoting for: the type of cover, how much it pays out, and for how long. */
public record Cover(CoverType type, BigDecimal sumAssured, int termYears) {
}
