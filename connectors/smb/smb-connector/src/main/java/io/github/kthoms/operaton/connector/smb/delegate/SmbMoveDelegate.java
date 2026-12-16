/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.delegate;

import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.internal.SmbAction;

/** Moves or renames a file or directory ({@code smb-move}). Parameters and results: see {@link AbstractSmbDelegate} and the README. */
public class SmbMoveDelegate extends AbstractSmbDelegate {

    /** Finds the servers through the engine that runs the task. */
    public SmbMoveDelegate() {
        super(SmbAction.MOVE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmbMoveDelegate(SmbServerRegistry registry) {
        super(SmbAction.MOVE, registry);
    }
}
