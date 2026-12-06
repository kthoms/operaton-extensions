/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.delegate;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;

/** Delegate for connector {@code twilio-verify-start}; see {@link AbstractTwilioDelegate}. */
public class VerifyStartDelegate extends AbstractTwilioDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public VerifyStartDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public VerifyStartDelegate(TwilioAccountRegistry registry) {
        super(TwilioAction.VERIFY_START, registry);
    }
}
