/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeConfig;

/**
 * The bounds a call is checked against before anything is sent.
 *
 * @param maxEntries the most events of one call
 * @param maxRequestBytes the most bytes the events of one call total, as EventBridge counts them
 * @param maxResources the most resource ARNs of one event
 * @param maxDepth the deepest nesting of a JSON detail or input
 * @param maxScheduleInputBytes the most UTF-8 bytes of a schedule's input
 */
public record Limits(int maxEntries, int maxRequestBytes, int maxResources, int maxDepth, int maxScheduleInputBytes) {

    /** The limits of a configuration. */
    public static Limits of(AwsEventbridgeConfig config) {
        return new Limits(
                config.getMaxEntries(),
                config.getMaxRequestBytes(),
                config.getMaxResources(),
                config.getMaxDetailDepth(),
                config.getMaxScheduleInputBytes());
    }

    /** The defaults of {@link AwsEventbridgeConfig}. */
    public static Limits defaults() {
        return of(new AwsEventbridgeConfig());
    }
}
