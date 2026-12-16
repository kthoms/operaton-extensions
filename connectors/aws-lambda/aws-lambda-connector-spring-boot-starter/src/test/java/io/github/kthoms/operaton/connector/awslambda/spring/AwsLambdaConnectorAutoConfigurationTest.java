/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.awslambda.AwsLambdaConnectorPlugin;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import io.github.kthoms.operaton.connector.awslambda.delegate.LambdaInvokeDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AwsLambdaConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.aws-lambda.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AwsLambdaConnectorAutoConfiguration.class));

    @Test
    void bindsConnectionsAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        P + "default-connection=main",
                        P + "string-variable-limit=3000",
                        P + "connections.main.endpoint=http://localhost:4566",
                        P + "connections.main.region=eu-west-1",
                        P + "connections.main.access-key=a",
                        P + "connections.main.secret-key=b",
                        P + "connections.main.max-sync-payload-bytes=2048",
                        P + "connections.main.socket-timeout=PT2M",
                        P + "connections.main.max-attempts=2",
                        P + "connections.other.region=eu-west-1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(AwsLambdaConnectorPlugin.class)
                            .hasSingleBean(LambdaInvokeDelegate.class);
                    LambdaRegistry registry = context.getBean(LambdaRegistry.class);
                    assertThat(registry.stringVariableLimit()).isEqualTo(3000);
                    var main = registry.connection(null).config();
                    assertThat(main.getMaxSyncPayloadBytes()).isEqualTo(2048);
                    assertThat(main.getSocketTimeout()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(main.getMaxAttempts()).isEqualTo(2);
                    assertThat(registry.connection("other").config().getRegion())
                            .isEqualTo("eu-west-1");
                });
    }

    @Test
    void refusesToStartWithoutConnections() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No Lambda connection configured"));
    }

    @Test
    void refusesToStartWithInvalidConnection() {
        runner.withPropertyValues(P + "connections.main.access-key=only-half", P + "connections.main.region=eu-west-1")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("access-key and secret-key must be set together"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void refusesToStartWithStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(P + "string-variable-limit=" + limit, P + "connections.main.region=eu-west-1")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AwsLambdaConnectorPlugin.class));
    }
}
