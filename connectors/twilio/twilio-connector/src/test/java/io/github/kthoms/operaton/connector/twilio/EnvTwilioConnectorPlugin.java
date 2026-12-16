/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its accounts from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvTwilioConnectorPlugin extends TwilioConnectorPlugin {

    public EnvTwilioConnectorPlugin() {
        this(System::getenv);
    }

    EnvTwilioConnectorPlugin(UnaryOperator<String> env) {
        TwilioAccountConfig config = new TwilioAccountConfig();
        config.setAccountSid(env.apply("TWILIO_ACCOUNT_SID"));
        config.setAuthToken(env.apply("TWILIO_AUTH_TOKEN"));
        config.setDefaultFrom(env.apply("TWILIO_FROM"));
        setAccounts(Map.of("default", config));
    }
}
