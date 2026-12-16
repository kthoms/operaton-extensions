/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its accounts from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvStripeConnectorPlugin extends StripeConnectorPlugin {

    public EnvStripeConnectorPlugin() {
        this(System::getenv);
    }

    EnvStripeConnectorPlugin(UnaryOperator<String> env) {
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(env.apply("STRIPE_API_KEY"));
        setAccounts(Map.of("default", config));
    }
}
