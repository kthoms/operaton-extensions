/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.delegate;

import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;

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
