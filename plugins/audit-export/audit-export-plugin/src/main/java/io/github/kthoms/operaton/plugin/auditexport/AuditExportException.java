/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

/** An export cycle failed: the sink refused or could not receive a batch, or the cursor could not be read or written. */
public class AuditExportException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AuditExportException(String message) {
        super(message);
    }

    public AuditExportException(String message, Throwable cause) {
        super(message, cause);
    }
}
