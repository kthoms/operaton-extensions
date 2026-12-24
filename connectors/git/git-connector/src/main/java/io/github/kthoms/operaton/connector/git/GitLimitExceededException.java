/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

/**
 * A configured bound was exceeded: clone size, number of files, file size, log entries, workspaces
 * or the operation deadline. The message names the limit and its property, never the offending
 * value's content.
 */
public class GitLimitExceededException extends GitConnectorException {

    private static final long serialVersionUID = 1L;

    public GitLimitExceededException(String message) {
        super(message);
    }

    public GitLimitExceededException(String message, Throwable cause) {
        super(message, cause);
    }
}
