/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.delegate;

import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;

/** Downloads a file ({@code sftp-get}). Parameters and results: see {@link AbstractSftpDelegate} and the README. */
public class SftpGetDelegate extends AbstractSftpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SftpGetDelegate() {
        super(SftpAction.GET, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SftpGetDelegate(SftpServerRegistry registry) {
        super(SftpAction.GET, registry);
    }
}
