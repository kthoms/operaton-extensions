/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.delegate;

import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;

/** Uploads a file ({@code smb-put}). Parameters and results: see {@link AbstractSmbDelegate} and the README. */
public class SmbPutDelegate extends AbstractSmbDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SmbPutDelegate() {
        super(SmbAction.PUT, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmbPutDelegate(SmbServerRegistry registry) {
        super(SmbAction.PUT, registry);
    }
}
