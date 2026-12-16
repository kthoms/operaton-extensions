/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its instance from environment variables and is
 * named in {@code bpm-platform.xml} with no properties.
 */
public class EnvJiraConnectorPlugin extends JiraConnectorPlugin {

    public EnvJiraConnectorPlugin() {
        this(System::getenv);
    }

    EnvJiraConnectorPlugin(UnaryOperator<String> env) {
        JiraInstanceConfig config = new JiraInstanceConfig();
        config.setDeployment("cloud");
        config.setBaseUrl(env.apply("JIRA_URL"));
        config.setEmail(env.apply("JIRA_EMAIL"));
        config.setApiToken(env.apply("JIRA_API_TOKEN"));
        setInstances(Map.of("default", config));
    }
}
