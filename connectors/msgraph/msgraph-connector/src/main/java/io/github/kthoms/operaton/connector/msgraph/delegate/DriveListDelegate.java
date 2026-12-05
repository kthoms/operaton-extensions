/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-drive-list}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class DriveListDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public DriveListDelegate() {
        super(GraphAction.DRIVE_LIST, null);
    }

    public DriveListDelegate(GraphAccountRegistry registry) {
        super(GraphAction.DRIVE_LIST, registry);
    }
}
