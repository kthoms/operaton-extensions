/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.inbound;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;

/**
 * No process instance with the file's business key waits for the message yet. Not a failure of the file: the file stays
 * and is offered again on every poll until an instance waits, it is not counted towards {@code max-attempts}.
 */
final class NoWaitingInstanceException extends WebdavConnectorException {

    private static final long serialVersionUID = 1L;

    NoWaitingInstanceException() {
        super("No process instance with the file's business key waits for the message");
    }
}
