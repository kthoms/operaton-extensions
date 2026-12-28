/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import java.util.regex.Pattern;

/**
 * The naming rules of Queue Storage queues
 * (https://learn.microsoft.com/rest/api/storageservices/naming-queues-and-metadata): 3 to 63 characters, lower-case
 * letters, digits and single hyphens, starting and ending with a letter or digit. Checked before a name reaches a URL,
 * so a queue name from process data can neither change the request path nor end up in a message. Not API.
 */
public final class QueueNames {

    private static final Pattern VALID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    private QueueNames() {}

    /**
     * @return the name
     * @throws IllegalArgumentException when it is not a valid queue name; the message never quotes the name
     */
    public static String check(String name) {
        if (name == null
                || name.length() < 3
                || name.length() > 63
                || !VALID.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "the queue name is not valid: 3 to 63 lower-case letters, digits and single hyphens, starting and ending with a letter or digit");
        }
        return name;
    }
}
