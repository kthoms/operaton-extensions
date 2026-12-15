/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.delegate;

import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;

/** Deletes an object ({@code gcs-delete}). Parameters and results: see {@link AbstractGcsDelegate} and the README. */
public class GcsDeleteDelegate extends AbstractGcsDelegate {

    /** Finds the stores through the engine that runs the task. */
    public GcsDeleteDelegate() {
        super(GcsAction.DELETE, null);
    }

    public GcsDeleteDelegate(GcsStoreRegistry registry) {
        super(GcsAction.DELETE, registry);
    }
}
