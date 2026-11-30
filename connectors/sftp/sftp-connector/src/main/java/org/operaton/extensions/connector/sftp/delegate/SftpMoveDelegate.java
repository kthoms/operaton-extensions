/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.sftp.delegate;

import org.operaton.extensions.connector.sftp.SftpServerRegistry;
import org.operaton.extensions.connector.sftp.internal.SftpAction;

/** Moves or renames a file or directory ({@code sftp-move}). Parameters and results: see {@link AbstractSftpDelegate} and the README. */
public class SftpMoveDelegate extends AbstractSftpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SftpMoveDelegate() {
        super(SftpAction.MOVE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SftpMoveDelegate(SftpServerRegistry registry) {
        super(SftpAction.MOVE, registry);
    }
}
