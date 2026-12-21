package com.amigoscode.protection.quotes.domain;

/**
 * Port: asks one insurer for a decision. The domain does not know or care that it is HTTP.
 * Tests use a fake; production uses the rules engine client.
 */
public interface UnderwritingEngine {

    /** @throws UnderwritingUnavailableException when no decision could be had from that insurer */
    Decision decide(Insurer insurer, Application application, int age);
}
