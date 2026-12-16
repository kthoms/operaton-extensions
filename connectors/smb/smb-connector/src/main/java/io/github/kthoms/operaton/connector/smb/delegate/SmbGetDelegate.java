/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.delegate;

import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;

/** Downloads a file ({@code smb-get}). Parameters and results: see {@link AbstractSmbDelegate} and the README. */
public class SmbGetDelegate extends AbstractSmbDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SmbGetDelegate() {
        super(SmbAction.GET, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmbGetDelegate(SmbServerRegistry registry) {
        super(SmbAction.GET, registry);
    }
}
