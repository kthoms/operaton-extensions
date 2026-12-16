/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its account from environment variables and is
 * named in {@code bpm-platform.xml} with no properties.
 */
public class EnvGithubConnectorPlugin extends GithubConnectorPlugin {

    public EnvGithubConnectorPlugin() {
        this(System::getenv);
    }

    EnvGithubConnectorPlugin(UnaryOperator<String> env) {
        GithubAccountConfig config = new GithubAccountConfig();
        String url = env.apply("GITHUB_API_URL");
        if (url != null) {
            config.setBaseUrl(url);
        }
        config.setToken(env.apply("GITHUB_TOKEN"));
        config.setDefaultOwner(env.apply("GITHUB_OWNER"));
        config.setDefaultRepo(env.apply("GITHUB_REPO"));
        setAccounts(Map.of("default", config));
    }
}
