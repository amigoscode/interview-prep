package com.amigoscode.protection.quotes;

import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.Outcome;
import com.amigoscode.protection.quotes.domain.UnderwritingEngine;
import com.amigoscode.protection.quotes.domain.UnderwritingUnavailableException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A hand-written fake of the port. Every insurer accepts at 10.00 unless told otherwise. */
public class FakeUnderwritingEngine implements UnderwritingEngine {

    private final Map<String, Decision> decisions = new HashMap<>();
    private final Set<String> down = new HashSet<>();
    public final List<Integer> agesAsked = new ArrayList<>();

    public FakeUnderwritingEngine decides(Decision decision) {
        decisions.put(decision.insurer().id(), decision);
        return this;
    }

    public FakeUnderwritingEngine isDown(String insurerId) {
        down.add(insurerId);
        return this;
    }

    @Override
    public Decision decide(Insurer insurer, Application application, int age) {
        agesAsked.add(age);
        if (down.contains(insurer.id())) {
            throw new UnderwritingUnavailableException(insurer.id() + " is down", null);
        }
        return decisions.getOrDefault(insurer.id(),
                new Decision(insurer, Outcome.ACCEPT, 0, new BigDecimal("10.00"), List.of()));
    }
}
