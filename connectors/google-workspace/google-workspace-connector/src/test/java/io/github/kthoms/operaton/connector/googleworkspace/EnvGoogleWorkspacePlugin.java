/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its accounts from environment variables and
 * is named in {@code bpm-platform.xml} with no properties.
 */
public class EnvGoogleWorkspacePlugin extends GoogleWorkspacePlugin {

    public EnvGoogleWorkspacePlugin() {
        this(System::getenv);
    }

    EnvGoogleWorkspacePlugin(UnaryOperator<String> env) {
        GoogleAccountConfig config = new GoogleAccountConfig();
        config.setServiceAccountKeyJson(env.apply("GOOGLE_SERVICE_ACCOUNT_KEY"));
        config.setSubject(env.apply("GOOGLE_SUBJECT"));
        setAccounts(Map.of("default", config));
    }
}
