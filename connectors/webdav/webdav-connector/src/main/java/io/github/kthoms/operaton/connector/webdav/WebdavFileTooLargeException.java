/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

/**
 * A file, or an answer, is larger than the configured limit: the call fails and nothing is
 * truncated. Thrown before the content reaches the process.
 */
public class WebdavFileTooLargeException extends WebdavConnectorException {

    private static final long serialVersionUID = 1L;

    public WebdavFileTooLargeException(String message) {
        super(message);
    }
}
