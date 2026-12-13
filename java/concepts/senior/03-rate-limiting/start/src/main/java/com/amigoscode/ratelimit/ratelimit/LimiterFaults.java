package com.amigoscode.ratelimit.ratelimit;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A hook the Redis fixed window calls right after it has counted a request. In production it does
 * nothing. ./demo --scenario crash and the tests use it to make the process "die" at exactly that
 * moment, which is otherwise a matter of luck: a deploy, an OOM kill, a lost connection.
 */
public interface LimiterFaults {

    LimiterFaults NONE = key -> { };

    void afterCount(String key);

    /** Throws {@link SimulatedCrash} the first time it is called, and never again. */
    static LimiterFaults crashOnce() {
        AtomicBoolean crashed = new AtomicBoolean();
        return key -> {
            if (crashed.compareAndSet(false, true)) {
                throw new SimulatedCrash(key);
            }
        };
    }

    /** Stands for the process dying: whatever the code was about to do next never happens. */
    final class SimulatedCrash extends RuntimeException {

        public SimulatedCrash(String key) {
            super("Simulated crash right after counting " + key);
        }
    }
}
