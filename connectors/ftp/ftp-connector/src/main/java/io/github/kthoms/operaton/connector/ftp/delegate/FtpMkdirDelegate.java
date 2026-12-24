/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.delegate;

import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;

/** Creates a directory ({@code ftp-mkdir}). Parameters and results: see {@link AbstractFtpDelegate} and the README. */
public class FtpMkdirDelegate extends AbstractFtpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public FtpMkdirDelegate() {
        super(FtpAction.MKDIR, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FtpMkdirDelegate(FtpServerRegistry registry) {
        super(FtpAction.MKDIR, registry);
    }
}
