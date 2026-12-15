/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.delegate;

import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;

/** Downloads an object into a file variable ({@code gcs-get}). Parameters and results: see {@link AbstractGcsDelegate} and the README. */
public class GcsGetDelegate extends AbstractGcsDelegate {

    /** Finds the stores through the engine that runs the task. */
    public GcsGetDelegate() {
        super(GcsAction.GET, null);
    }

    public GcsGetDelegate(GcsStoreRegistry registry) {
        super(GcsAction.GET, registry);
    }
}
