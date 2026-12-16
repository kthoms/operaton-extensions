/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.delegate;

import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;

/** Creates a signed URL ({@code gcs-signed-url}). Parameters and results: see {@link AbstractGcsDelegate} and the README. */
public class GcsSignedUrlDelegate extends AbstractGcsDelegate {

    /** Finds the stores through the engine that runs the task. */
    public GcsSignedUrlDelegate() {
        super(GcsAction.SIGNED_URL, null);
    }

    public GcsSignedUrlDelegate(GcsStoreRegistry registry) {
        super(GcsAction.SIGNED_URL, registry);
    }
}
