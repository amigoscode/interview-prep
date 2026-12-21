package com.amigoscode.protection.quotes.web;

import java.util.List;

public record QuoteResponse(
        String insurerId,
        String insurerName,
        String outcome,
        double monthlyPremium,
        List<String> reasons) {
}
