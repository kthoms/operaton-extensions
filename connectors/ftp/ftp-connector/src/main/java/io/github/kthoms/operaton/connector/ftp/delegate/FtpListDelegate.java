/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.delegate;

import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;

/** Lists a directory ({@code ftp-list}). Parameters and results: see {@link AbstractFtpDelegate} and the README. */
public class FtpListDelegate extends AbstractFtpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public FtpListDelegate() {
        super(FtpAction.LIST, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FtpListDelegate(FtpServerRegistry registry) {
        super(FtpAction.LIST, registry);
    }
}
