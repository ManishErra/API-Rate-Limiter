package com.ratelimiter;

/**
 * Functional interface for providing monotonic time in nanoseconds.
 * Allows deterministic unit testing without waiting for real time.
 */
@FunctionalInterface
public interface NanoClock {
    /**
     * Returns current monotonic time in nanoseconds.
     *
     * @return monotonic timestamp in nanoseconds
     */
    long nanoTime();

    /**
     * Default system clock using System.nanoTime().
     */
    static NanoClock system() {
        return System::nanoTime;
    }
}
