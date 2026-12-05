/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-drive-upload}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class DriveUploadDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public DriveUploadDelegate() {
        super(GraphAction.DRIVE_UPLOAD, null);
    }

    public DriveUploadDelegate(GraphAccountRegistry registry) {
        super(GraphAction.DRIVE_UPLOAD, registry);
    }
}
