/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-mail-send}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class MailSendDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public MailSendDelegate() {
        super(GraphAction.MAIL_SEND, null);
    }

    public MailSendDelegate(GraphAccountRegistry registry) {
        super(GraphAction.MAIL_SEND, registry);
    }
}
