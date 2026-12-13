package com.amigoscode.pool.report;

/** Postgres refused the report's query, for example because of a negative limit. A 400. */
public class ReportRejectedException extends RuntimeException {

    public ReportRejectedException(String message, Throwable cause) {
        super(message, cause);
    }
}
