/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.delegate;

import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;

/** Deletes a file or directory ({@code ftp-delete}). Parameters and results: see {@link AbstractFtpDelegate} and the README. */
public class FtpDeleteDelegate extends AbstractFtpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public FtpDeleteDelegate() {
        super(FtpAction.DELETE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FtpDeleteDelegate(FtpServerRegistry registry) {
        super(FtpAction.DELETE, registry);
    }
}
