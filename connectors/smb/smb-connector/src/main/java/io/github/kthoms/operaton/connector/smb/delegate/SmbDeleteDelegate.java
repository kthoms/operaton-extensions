/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.delegate;

import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;

/** Deletes a file or directory ({@code smb-delete}). Parameters and results: see {@link AbstractSmbDelegate} and the README. */
public class SmbDeleteDelegate extends AbstractSmbDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SmbDeleteDelegate() {
        super(SmbAction.DELETE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmbDeleteDelegate(SmbServerRegistry registry) {
        super(SmbAction.DELETE, registry);
    }
}
