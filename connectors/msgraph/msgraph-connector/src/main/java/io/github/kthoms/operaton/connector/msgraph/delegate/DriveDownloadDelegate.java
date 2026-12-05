/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-drive-download}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class DriveDownloadDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public DriveDownloadDelegate() {
        super(GraphAction.DRIVE_DOWNLOAD, null);
    }

    public DriveDownloadDelegate(GraphAccountRegistry registry) {
        super(GraphAction.DRIVE_DOWNLOAD, registry);
    }
}
