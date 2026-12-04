/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.delegate;

import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;

/** Lists a directory ({@code sftp-list}). Parameters and results: see {@link AbstractSftpDelegate} and the README. */
public class SftpListDelegate extends AbstractSftpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SftpListDelegate() {
        super(SftpAction.LIST, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SftpListDelegate(SftpServerRegistry registry) {
        super(SftpAction.LIST, registry);
    }
}
