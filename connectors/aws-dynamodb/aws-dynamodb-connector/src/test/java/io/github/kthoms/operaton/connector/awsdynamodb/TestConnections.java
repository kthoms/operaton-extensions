/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

/** Connection configurations for operaton.cfg.xml: the LocalStack endpoint of {@link LocalStackSupport}. */
public final class TestConnections {

    private TestConnections() {}

    public static DynamoDbConnectionConfig shipments() {
        LocalStackSupport.ensureStarted();
        return LocalStackSupport.connectionConfig();
    }
}
