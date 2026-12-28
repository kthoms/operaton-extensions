/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.delegate;

import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;

/** Moves or renames a file or directory ({@code ftp-move}). Parameters and results: see {@link AbstractFtpDelegate} and the README. */
public class FtpMoveDelegate extends AbstractFtpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public FtpMoveDelegate() {
        super(FtpAction.MOVE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FtpMoveDelegate(FtpServerRegistry registry) {
        super(FtpAction.MOVE, registry);
    }
}
