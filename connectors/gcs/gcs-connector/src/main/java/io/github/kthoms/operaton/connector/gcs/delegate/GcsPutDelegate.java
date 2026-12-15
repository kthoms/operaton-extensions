/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.delegate;

import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;

/** Uploads an object ({@code gcs-put}). Parameters and results: see {@link AbstractGcsDelegate} and the README. */
public class GcsPutDelegate extends AbstractGcsDelegate {

    /** Finds the stores through the engine that runs the task. */
    public GcsPutDelegate() {
        super(GcsAction.PUT, null);
    }

    public GcsPutDelegate(GcsStoreRegistry registry) {
        super(GcsAction.PUT, registry);
    }
}
