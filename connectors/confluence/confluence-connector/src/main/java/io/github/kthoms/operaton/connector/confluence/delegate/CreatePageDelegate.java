/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.delegate;

import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;

/** Runs {@code confluence-create-page}. Parameters and results: see {@link AbstractConfluenceDelegate} and the README. */
public class CreatePageDelegate extends AbstractConfluenceDelegate {

    /** Finds the instances through the engine that runs the task. */
    public CreatePageDelegate() {
        super(ConfluenceAction.CREATE_PAGE, null);
    }

    public CreatePageDelegate(ConfluenceInstanceRegistry registry) {
        super(ConfluenceAction.CREATE_PAGE, registry);
    }
}
