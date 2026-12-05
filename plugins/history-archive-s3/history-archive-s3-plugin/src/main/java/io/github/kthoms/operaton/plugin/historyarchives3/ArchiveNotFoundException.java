/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

/** No archive document exists for a process instance. */
public class ArchiveNotFoundException extends HistoryArchiveException {

    private static final long serialVersionUID = 1L;

    private final String processInstanceId;

    /**
     * Creates the exception.
     *
     * @param processInstanceId the process instance that has no archive
     * @param message the message, naming the bucket and the keys that were tried
     */
    public ArchiveNotFoundException(String processInstanceId, String message) {
        super(message);
        this.processInstanceId = processInstanceId;
    }

    /** The process instance that has no archive. */
    public String getProcessInstanceId() {
        return processInstanceId;
    }
}
