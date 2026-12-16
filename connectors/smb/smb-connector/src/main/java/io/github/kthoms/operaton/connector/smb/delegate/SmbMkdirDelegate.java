/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.delegate;

import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;

/** Creates a directory ({@code smb-mkdir}). Parameters and results: see {@link AbstractSmbDelegate} and the README. */
public class SmbMkdirDelegate extends AbstractSmbDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SmbMkdirDelegate() {
        super(SmbAction.MKDIR, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmbMkdirDelegate(SmbServerRegistry registry) {
        super(SmbAction.MKDIR, registry);
    }
}
