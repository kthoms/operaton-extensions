/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.delegate;

import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;

/** Runs {@code zendesk-create-ticket}. Parameters and results: see {@link AbstractZendeskDelegate} and the README. */
public class CreateTicketDelegate extends AbstractZendeskDelegate {

    /** Finds the instances through the engine that runs the task. */
    public CreateTicketDelegate() {
        super(ZendeskAction.CREATE_TICKET, null);
    }

    public CreateTicketDelegate(ZendeskInstanceRegistry registry) {
        super(ZendeskAction.CREATE_TICKET, registry);
    }
}
