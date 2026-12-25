/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.delegate;

import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;

/** Uploads a file ({@code ftp-put}). Parameters and results: see {@link AbstractFtpDelegate} and the README. */
public class FtpPutDelegate extends AbstractFtpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public FtpPutDelegate() {
        super(FtpAction.PUT, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FtpPutDelegate(FtpServerRegistry registry) {
        super(FtpAction.PUT, registry);
    }
}
