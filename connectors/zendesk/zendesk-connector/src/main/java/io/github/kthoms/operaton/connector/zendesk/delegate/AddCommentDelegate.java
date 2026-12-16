/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.delegate;

import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;

/** Runs {@code zendesk-add-comment}. Parameters and results: see {@link AbstractZendeskDelegate} and the README. */
public class AddCommentDelegate extends AbstractZendeskDelegate {

    /** Finds the instances through the engine that runs the task. */
    public AddCommentDelegate() {
        super(ZendeskAction.ADD_COMMENT, null);
    }

    public AddCommentDelegate(ZendeskInstanceRegistry registry) {
        super(ZendeskAction.ADD_COMMENT, registry);
    }
}
