package com.amigoscode.migrations.release;

import com.amigoscode.migrations.customer.CustomerCode;

/** One version of the app: its number, the code it runs, and the schema version it migrates to. */
public record Release(Plan plan, int number, CustomerCode code) {

    public String label() {
        return "v" + number;
    }

    /** Release vN migrates up to VN when it starts. */
    public String flywayTarget() {
        return String.valueOf(number);
    }
}
