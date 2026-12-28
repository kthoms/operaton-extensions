/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its instance from environment variables and is
 * named in {@code bpm-platform.xml} with no properties.
 */
public class EnvConfluenceConnectorPlugin extends ConfluenceConnectorPlugin {

    public EnvConfluenceConnectorPlugin() {
        this(System::getenv);
    }

    EnvConfluenceConnectorPlugin(UnaryOperator<String> env) {
        ConfluenceInstanceConfig config = new ConfluenceInstanceConfig();
        config.setDeployment("cloud");
        config.setBaseUrl(env.apply("CONFLUENCE_URL"));
        config.setEmail(env.apply("CONFLUENCE_EMAIL"));
        config.setApiToken(env.apply("CONFLUENCE_API_TOKEN"));
        setInstances(Map.of("default", config));
    }
}
