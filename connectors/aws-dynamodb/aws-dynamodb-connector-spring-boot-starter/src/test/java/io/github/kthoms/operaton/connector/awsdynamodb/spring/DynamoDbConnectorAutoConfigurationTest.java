/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorPlugin;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbPutDelegate;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbQueryDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DynamoDbConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.aws-dynamodb.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DynamoDbConnectorAutoConfiguration.class));

    @Test
    void bindsConnectionsAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(
                        P + "default-connection=shipments",
                        P + "connections.shipments.endpoint=http://localhost:4566",
                        P + "connections.shipments.region=eu-west-1",
                        P + "connections.shipments.access-key=a",
                        P + "connections.shipments.secret-key=b",
                        P + "connections.shipments.max-items=250",
                        P + "connections.shipments.max-response-bytes=2048",
                        P + "connections.shipments.call-timeout=PT2M",
                        P + "connections.audit.region=eu-west-1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(DynamoDbConnectorPlugin.class)
                            .hasSingleBean(DynamoDbPutDelegate.class)
                            .hasSingleBean(DynamoDbQueryDelegate.class);
                    DynamoDbConnectionRegistry registry = context.getBean(DynamoDbConnectionRegistry.class);
                    assertThat(registry.connection(null).config().getMaxItems()).isEqualTo(250);
                    assertThat(registry.connection(null).config().getMaxResponseBytes())
                            .isEqualTo(2048);
                    assertThat(registry.connection("shipments").config().getCallTimeout())
                            .isEqualTo(Duration.ofMinutes(2));
                    assertThat(registry.connection("audit").config().getMaxItems())
                            .isEqualTo(100);
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String[] connection = {P + "connections.shipments.region=eu-west-1"};
        runner.withPropertyValues(connection)
                .run(context -> assertThat(context.getBean(DynamoDbConnectionRegistry.class)
                                .stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(connection)
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(context.getBean(DynamoDbConnectionRegistry.class)
                                .stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues(connection)
                    .withPropertyValues(P + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void refusesToStartWithoutConnections() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No DynamoDB connection configured"));
    }

    @Test
    void refusesToStartWithInvalidConnection() {
        runner.withPropertyValues(
                        P + "connections.shipments.access-key=only-half", P + "connections.shipments.region=eu-west-1")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("access-key and secret-key must be set together"));
        runner.withPropertyValues(P + "connections.shipments.max-items=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-items must be between 1 and 10000, was 0"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(DynamoDbConnectorPlugin.class));
    }
}
