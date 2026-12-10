/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

/** Connection configurations for {@code operaton.cfg.xml}, built from the system properties of the test. */
public final class TestConnections {

    private TestConnections() {}

    public static LambdaConfig main() {
        return connection();
    }

    /** A connection with small payload limits so tests can exceed them without megabytes of data. */
    public static LambdaConfig small() {
        LambdaConfig config = connection();
        config.setMaxSyncPayloadBytes(100);
        config.setMaxAsyncPayloadBytes(50);
        return config;
    }

    /** A connection to {@link RecordingLambdaStub}: for what the Python runtime of LocalStack cannot show. */
    public static LambdaConfig stub() {
        LambdaConfig config = new LambdaConfig();
        config.setEndpoint(System.getProperty("lambda.test.stubEndpoint"));
        config.setRegion("us-east-1");
        config.setAccessKey("stub-access");
        config.setSecretKey("stub-secret");
        return config;
    }

    private static LambdaConfig connection() {
        LambdaConfig config = new LambdaConfig();
        config.setEndpoint(System.getProperty("lambda.test.endpoint"));
        config.setRegion("us-east-1");
        config.setAccessKey(System.getProperty("lambda.test.accessKey"));
        config.setSecretKey(System.getProperty("lambda.test.secretKey"));
        return config;
    }
}
