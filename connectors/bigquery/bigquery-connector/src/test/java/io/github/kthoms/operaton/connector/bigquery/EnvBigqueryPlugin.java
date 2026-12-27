/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The subclass the README documents for a shared engine: it builds its connection from environment variables and is
 * named in {@code bpm-platform.xml} with no properties.
 */
public class EnvBigqueryPlugin extends BigqueryPlugin {

    public EnvBigqueryPlugin() {
        this(System::getenv);
    }

    EnvBigqueryPlugin(UnaryOperator<String> env) {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId(env.apply("BIGQUERY_PROJECT_ID"));
        config.setCredentialsFile(env.apply("BIGQUERY_CREDENTIALS_FILE"));
        setConnections(Map.of("default", config));
    }
}
