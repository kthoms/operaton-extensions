/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.delegate;

import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;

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
