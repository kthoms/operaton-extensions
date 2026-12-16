/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.delegate;

import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;

/** Runs {@code zendesk-search-tickets}. Parameters and results: see {@link AbstractZendeskDelegate} and the README. */
public class SearchTicketsDelegate extends AbstractZendeskDelegate {

    /** Finds the instances through the engine that runs the task. */
    public SearchTicketsDelegate() {
        super(ZendeskAction.SEARCH_TICKETS, null);
    }

    public SearchTicketsDelegate(ZendeskInstanceRegistry registry) {
        super(ZendeskAction.SEARCH_TICKETS, registry);
    }
}
