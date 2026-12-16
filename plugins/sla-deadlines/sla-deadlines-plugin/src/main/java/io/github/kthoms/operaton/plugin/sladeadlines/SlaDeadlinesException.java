/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

/**
 * An SLA declaration, configuration or breach delivery failed. The message names what was attempted and the
 * identifiers involved; the cause is chained. Thrown inside the engine, so a deployment or a job fails visibly
 * (retries, then an incident) instead of the SLA being dropped.
 */
public class SlaDeadlinesException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SlaDeadlinesException(String message) {
        super(message);
    }

    public SlaDeadlinesException(String message, Throwable cause) {
        super(message, cause);
    }
}
