/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.delegate;

import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;

/** Runs {@code zendesk-update-ticket}. Parameters and results: see {@link AbstractZendeskDelegate} and the README. */
public class UpdateTicketDelegate extends AbstractZendeskDelegate {

    /** Finds the instances through the engine that runs the task. */
    public UpdateTicketDelegate() {
        super(ZendeskAction.UPDATE_TICKET, null);
    }

    public UpdateTicketDelegate(ZendeskInstanceRegistry registry) {
        super(ZendeskAction.UPDATE_TICKET, registry);
    }
}
