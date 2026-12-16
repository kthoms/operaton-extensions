/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine, whose {@code bpm-platform.xml} cannot set the plugin's map of
 * account objects: it builds its account from environment variables. The README shows this class; {@link
 * SharedEnginePluginTest} registers it with no properties.
 */
public class EnvGitlabConnectorPlugin extends GitlabConnectorPlugin {

    public EnvGitlabConnectorPlugin() {
        this(System::getenv);
    }

    EnvGitlabConnectorPlugin(UnaryOperator<String> env) {
        GitlabAccountConfig config = new GitlabAccountConfig();
        String url = env.apply("GITLAB_URL");
        if (url != null) {
            config.setBaseUrl(url);
        }
        config.setToken(env.apply("GITLAB_TOKEN"));
        config.setDefaultProject(env.apply("GITLAB_PROJECT"));
        setAccounts(Map.of("default", config));
    }
}
