/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.delegate;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;

/** Delegate for connector {@code twilio-fetch-message}; see {@link AbstractTwilioDelegate}. */
public class FetchMessageDelegate extends AbstractTwilioDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public FetchMessageDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public FetchMessageDelegate(TwilioAccountRegistry registry) {
        super(TwilioAction.FETCH_MESSAGE, registry);
    }
}
