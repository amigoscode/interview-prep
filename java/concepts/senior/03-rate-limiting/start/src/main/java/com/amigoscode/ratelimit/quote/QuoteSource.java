package com.amigoscode.ratelimit.quote;

/** Where quotes come from. */
public interface QuoteSource {

    /** @param client who asked: an API key or "anonymous". Only used to observe who got served when. */
    Quote load(String symbol, String client);
}
