/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.delegate;

import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;

/** Lists a directory ({@code smb-list}). Parameters and results: see {@link AbstractSmbDelegate} and the README. */
public class SmbListDelegate extends AbstractSmbDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SmbListDelegate() {
        super(SmbAction.LIST, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmbListDelegate(SmbServerRegistry registry) {
        super(SmbAction.LIST, registry);
    }
}
