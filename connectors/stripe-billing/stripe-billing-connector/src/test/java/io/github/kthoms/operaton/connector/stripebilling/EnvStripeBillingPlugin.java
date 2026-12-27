/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its accounts from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvStripeBillingPlugin extends StripeBillingPlugin {

    public EnvStripeBillingPlugin() {
        this(System::getenv);
    }

    EnvStripeBillingPlugin(UnaryOperator<String> env) {
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(env.apply("STRIPE_API_KEY"));
        setAccounts(Map.of("default", config));
    }
}
