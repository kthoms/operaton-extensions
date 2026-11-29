/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.sftp.delegate;

import org.operaton.extensions.connector.sftp.SftpServerRegistry;
import org.operaton.extensions.connector.sftp.internal.SftpAction;

/** Uploads a file ({@code sftp-put}). Parameters and results: see {@link AbstractSftpDelegate} and the README. */
public class SftpPutDelegate extends AbstractSftpDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SftpPutDelegate() {
        super(SftpAction.PUT, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SftpPutDelegate(SftpServerRegistry registry) {
        super(SftpAction.PUT, registry);
    }
}
