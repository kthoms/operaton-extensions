/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.delegate;

import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;

/** Downloads a file ({@code ftp-get}). Parameters and results: see {@link AbstractFtpDelegate} and the README. */
public class FtpGetDelegate extends AbstractFtpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public FtpGetDelegate() {
        super(FtpAction.GET, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FtpGetDelegate(FtpServerRegistry registry) {
        super(FtpAction.GET, registry);
    }
}
