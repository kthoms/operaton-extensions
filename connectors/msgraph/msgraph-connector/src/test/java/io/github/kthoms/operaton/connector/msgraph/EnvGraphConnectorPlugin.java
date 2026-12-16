/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its accounts from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvGraphConnectorPlugin extends GraphConnectorPlugin {

    public EnvGraphConnectorPlugin() {
        this(System::getenv);
    }

    EnvGraphConnectorPlugin(UnaryOperator<String> env) {
        GraphAccountConfig config = new GraphAccountConfig();
        config.setTenantId(env.apply("MSGRAPH_TENANT_ID"));
        config.setClientId(env.apply("MSGRAPH_CLIENT_ID"));
        config.setClientSecret(env.apply("MSGRAPH_CLIENT_SECRET"));
        setAccounts(Map.of("default", config));
    }
}
