/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.sftp.delegate;

import org.operaton.extensions.connector.sftp.SftpServerRegistry;
import org.operaton.extensions.connector.sftp.internal.SftpAction;

/** Creates a directory ({@code sftp-mkdir}). Parameters and results: see {@link AbstractSftpDelegate} and the README. */
public class SftpMkdirDelegate extends AbstractSftpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SftpMkdirDelegate() {
        super(SftpAction.MKDIR, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SftpMkdirDelegate(SftpServerRegistry registry) {
        super(SftpAction.MKDIR, registry);
    }
}
