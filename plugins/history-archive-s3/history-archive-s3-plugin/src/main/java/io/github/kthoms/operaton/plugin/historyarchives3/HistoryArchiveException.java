/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

/**
 * Archiving or reading an archive failed. The message names the process instance, the bucket and
 * the key involved; the cause is chained. Thrown from batch jobs, it makes the job fail, retry and
 * finally create an incident.
 */
public class HistoryArchiveException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what failed, with identifiers
     */
    public HistoryArchiveException(String message) {
        super(message);
    }

    /**
     * Creates the exception.
     *
     * @param message what failed, with identifiers
     * @param cause the cause
     */
    public HistoryArchiveException(String message, Throwable cause) {
        super(message, cause);
    }
}
