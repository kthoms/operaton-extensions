/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.time.Duration;

/**
 * Immutable settings of one plugin instance, validated on creation.
 *
 * @param tablePrefix prefix of the inbox table, the engine's {@code databaseTablePrefix}
 * @param initialDelay delay after the first failed attempt
 * @param backoffMultiplier factor between two delays, at least 1
 * @param maxDelay upper bound of the delay
 * @param maxAttempts attempts without a match until the entry is dead
 * @param defaultTtl time to live of requests that bring none, or null for no expiry
 * @param jobRetries retries of the engine job that delivers an entry, for failures other than "no match"
 */
record InboxSettings(
        String tablePrefix,
        Duration initialDelay,
        double backoffMultiplier,
        Duration maxDelay,
        int maxAttempts,
        Duration defaultTtl,
        int jobRetries) {

    static final String TABLE = "OPR_CORRELATION_INBOX";

    InboxSettings {
        if (tablePrefix == null) {
            throw new IllegalArgumentException("tablePrefix must not be null (use an empty string for none)");
        }
        requirePositive("initialDelay", initialDelay);
        requirePositive("maxDelay", maxDelay);
        if (maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException(
                    "maxDelay " + maxDelay + " must not be shorter than initialDelay " + initialDelay);
        }
        if (Double.isNaN(backoffMultiplier) || backoffMultiplier < 1.0) {
            throw new IllegalArgumentException("backoffMultiplier must be at least 1, was " + backoffMultiplier);
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1, was " + maxAttempts);
        }
        if (defaultTtl != null) {
            requirePositive("defaultTtl", defaultTtl);
        }
        if (jobRetries < 1) {
            throw new IllegalArgumentException("jobRetries must be at least 1, was " + jobRetries);
        }
    }

    String table() {
        return tablePrefix + TABLE;
    }

    /** The delay before the next attempt after {@code attempts} (at least 1) attempts without a match. */
    Duration delayAfter(int attempts) {
        double millis = initialDelay.toMillis() * Math.pow(backoffMultiplier, attempts - 1.0);
        if (millis >= maxDelay.toMillis()) {
            return maxDelay;
        }
        return Duration.ofMillis((long) millis);
    }

    /** Upper bound of every configured or requested duration: 100 years keep all date arithmetic in range. */
    static final Duration MAX_DURATION = Duration.ofDays(36_500);

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be a positive duration, was " + value);
        }
        requireWithinBound(name, value);
    }

    /** Refuses a duration above {@link #MAX_DURATION}: it would overflow late, inside a job, as an incident. */
    static void requireWithinBound(String name, Duration value) {
        if (value.compareTo(MAX_DURATION) > 0) {
            throw new IllegalArgumentException(
                    name + " must not be longer than " + MAX_DURATION + " (100 years), was " + value);
        }
    }
}
