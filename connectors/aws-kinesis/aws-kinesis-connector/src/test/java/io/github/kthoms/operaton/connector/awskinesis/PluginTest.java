/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awskinesis.inbound.InboundSubscription;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Startup failures are loud: nothing starts half way. */
class PluginTest {

    static final AwsKinesisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static InboundSubscription subscription(String name, String stream) {
        return InboundSubscription.builder(name).stream(stream)
                .startProcess("wait-task")
                .build();
    }

    @Test
    void aMissingStreamStopsTheStartup() {
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(subscription("orders", "no-such-stream")));
        try {
            assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AwsKinesisException.class)
                    .hasMessageContaining("ResourceNotFoundException");
        } finally {
            plugin.close();
        }
    }

    @Test
    void twoSubscriptionsWithOneNameAreRefused() {
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(subscription("orders", "a"), subscription("orders", "b")));
        try {
            assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AwsKinesisException.class)
                    .hasMessageContaining("named 'orders'");
        } finally {
            plugin.close();
        }
    }

    @Test
    void aSubscriptionWithAnUnknownConnectionIsRefused() {
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("orders").connection("nope").stream("a")
                .startProcess("p")
                .build()));
        try {
            assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AwsKinesisException.class)
                    .hasMessageContaining("not configured");
        } finally {
            plugin.close();
        }
    }

    @Test
    void anInvalidConnectionStopsTheEngineStartup() {
        AwsConnectionConfig bad = new AwsConnectionConfig();
        bad.setAccessKey("only-one");
        AwsKinesisConnectorPlugin plugin = new AwsKinesisConnectorPlugin();
        plugin.setConnections(Map.of("aws", bad));
        assertThatThrownBy(plugin::getRegistry).isInstanceOf(AwsKinesisException.class);
    }

    @Test
    void aSecondStartFailsAndASecondCloseIsANoOp() {
        String stream = LocalStackSupport.createStream("lifecycle", 1);
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(subscription("lifecycle", stream)));
        try {
            plugin.startConsumers(engine.getProcessEngine());
            org.assertj.core.api.Assertions.assertThat(plugin.getConsumers()).hasSize(1);

            assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already started");
            org.assertj.core.api.Assertions.assertThat(plugin.getConsumers())
                    .as("the running consumer is left alone")
                    .hasSize(1);
        } finally {
            plugin.close();
        }
        org.assertj.core.api.Assertions.assertThat(plugin.getConsumers()).isEmpty();
        org.assertj.core.api.Assertions.assertThatCode(plugin::close).doesNotThrowAnyException();
        assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }
}
