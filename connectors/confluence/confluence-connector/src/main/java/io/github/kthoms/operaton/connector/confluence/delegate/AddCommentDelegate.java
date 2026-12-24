/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.delegate;

import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;

/** Runs {@code confluence-add-comment}. Parameters and results: see {@link AbstractConfluenceDelegate} and the README. */
public class AddCommentDelegate extends AbstractConfluenceDelegate {

    /** Finds the instances through the engine that runs the task. */
    public AddCommentDelegate() {
        super(ConfluenceAction.ADD_COMMENT, null);
    }

    public AddCommentDelegate(ConfluenceInstanceRegistry registry) {
        super(ConfluenceAction.ADD_COMMENT, registry);
    }
}
