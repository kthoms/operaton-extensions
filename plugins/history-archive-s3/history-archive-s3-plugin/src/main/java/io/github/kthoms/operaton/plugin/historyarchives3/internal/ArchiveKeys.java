/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

/** Validation of process instance ids before they become part of an object key. */
final class ArchiveKeys {

    private ArchiveKeys() {}

    /**
     * Fails for an id that is blank or could change the key's structure.
     *
     * @param processInstanceId the id
     * @return the id
     */
    static String requireValid(String processInstanceId) {
        if (processInstanceId == null || processInstanceId.isBlank()) {
            throw new IllegalArgumentException("The process instance id must not be blank");
        }
        if (processInstanceId.contains("/") || processInstanceId.contains("..")) {
            throw new IllegalArgumentException(
                    "The process instance id '" + processInstanceId + "' must not contain '/' or '..'");
        }
        return processInstanceId;
    }
}
