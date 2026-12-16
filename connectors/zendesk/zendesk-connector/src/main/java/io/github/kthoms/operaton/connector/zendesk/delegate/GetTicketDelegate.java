/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.delegate;

import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;

/** Runs {@code zendesk-get-ticket}. Parameters and results: see {@link AbstractZendeskDelegate} and the README. */
public class GetTicketDelegate extends AbstractZendeskDelegate {

    /** Finds the instances through the engine that runs the task. */
    public GetTicketDelegate() {
        super(ZendeskAction.GET_TICKET, null);
    }

    public GetTicketDelegate(ZendeskInstanceRegistry registry) {
        super(ZendeskAction.GET_TICKET, registry);
    }
}
