/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.delegate;

import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;

/** Copies or moves an object ({@code gcs-copy}). Parameters and results: see {@link AbstractGcsDelegate} and the README. */
public class GcsCopyDelegate extends AbstractGcsDelegate {

    /** Finds the stores through the engine that runs the task. */
    public GcsCopyDelegate() {
        super(GcsAction.COPY, null);
    }

    public GcsCopyDelegate(GcsStoreRegistry registry) {
        super(GcsAction.COPY, registry);
    }
}
