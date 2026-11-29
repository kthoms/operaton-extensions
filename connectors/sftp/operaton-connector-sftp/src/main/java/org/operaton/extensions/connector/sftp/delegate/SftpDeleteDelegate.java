/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.sftp.delegate;

import org.operaton.extensions.connector.sftp.SftpServerRegistry;
import org.operaton.extensions.connector.sftp.internal.SftpAction;

/** Deletes a file or directory ({@code sftp-delete}). Parameters and results: see {@link AbstractSftpDelegate} and the README. */
public class SftpDeleteDelegate extends AbstractSftpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SftpDeleteDelegate() {
        super(SftpAction.DELETE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SftpDeleteDelegate(SftpServerRegistry registry) {
        super(SftpAction.DELETE, registry);
    }
}
