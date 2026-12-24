/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.delegate;

import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;

/** Runs {@code confluence-add-attachment}. Parameters and results: see {@link AbstractConfluenceDelegate} and the README. */
public class AddAttachmentDelegate extends AbstractConfluenceDelegate {

    /** Finds the instances through the engine that runs the task. */
    public AddAttachmentDelegate() {
        super(ConfluenceAction.ADD_ATTACHMENT, null);
    }

    public AddAttachmentDelegate(ConfluenceInstanceRegistry registry) {
        super(ConfluenceAction.ADD_ATTACHMENT, registry);
    }
}
