/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import java.util.regex.Pattern;

/**
 * The Event Hubs naming rule for an event hub: 1 to 256 characters, letters, digits, periods, hyphens and underscores,
 * starting and ending with a letter or digit (Azure resource naming rules, {@code Microsoft.EventHub/namespaces/
 * eventhubs}). An event hub name can come from process data, so it is checked before a producer (and an AMQP
 * connection) is created for it. Not API.
 */
public final class EventHubNames {

    /** The longest event hub name. */
    public static final int MAX_LENGTH = 256;

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?");

    private EventHubNames() {}

    /**
     * Checks an event hub name.
     *
     * @return the name
     * @throws IllegalArgumentException when it breaks the naming rule; the message does not quote the name, which may
     *     be process data
     */
    public static String check(String eventHub) {
        if (eventHub == null || eventHub.isEmpty()) {
            throw new IllegalArgumentException("an event hub name is required");
        }
        if (eventHub.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("the event hub name has " + eventHub.length() + " characters, at most "
                    + MAX_LENGTH + " are allowed (the name is not shown)");
        }
        if (!NAME.matcher(eventHub).matches()) {
            throw new IllegalArgumentException("the event hub name breaks the Event Hubs naming rule: letters, digits,"
                    + " '.', '-' and '_', starting and ending with a letter or digit (the name is not shown)");
        }
        return eventHub;
    }
}
