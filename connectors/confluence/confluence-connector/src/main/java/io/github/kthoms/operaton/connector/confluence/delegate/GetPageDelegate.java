/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.delegate;

import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;

/** Runs {@code confluence-get-page}. Parameters and results: see {@link AbstractConfluenceDelegate} and the README. */
public class GetPageDelegate extends AbstractConfluenceDelegate {

    /** Finds the instances through the engine that runs the task. */
    public GetPageDelegate() {
        super(ConfluenceAction.GET_PAGE, null);
    }

    public GetPageDelegate(ConfluenceInstanceRegistry registry) {
        super(ConfluenceAction.GET_PAGE, registry);
    }
}
