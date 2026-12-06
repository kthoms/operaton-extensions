/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.delegate;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;

/** Delegate for connector {@code twilio-send-message}; see {@link AbstractTwilioDelegate}. */
public class SendMessageDelegate extends AbstractTwilioDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public SendMessageDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SendMessageDelegate(TwilioAccountRegistry registry) {
        super(TwilioAction.SEND_MESSAGE, registry);
    }
}
