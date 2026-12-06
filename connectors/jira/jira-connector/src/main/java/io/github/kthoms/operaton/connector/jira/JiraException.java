/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

/**
 * A Jira call cannot be made or its answer cannot be used: invalid configuration, invalid call
 * parameters, an answer that lacks what the operation needs, or a transport failure. Messages
 * never contain credentials or data of the issues (summaries, comments, names).
 */
public class JiraException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public JiraException(String message) {
        super(message);
    }

    public JiraException(String message, Throwable cause) {
        super(message, cause);
    }
}
