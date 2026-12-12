/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit of the outbound delegate inside a real engine (H2, Spin JSON) against the Pub/Sub emulator. An
 * {@code IMMEDIATE} send returns a message id; the limit bounds how that id is stored. A send that cannot be
 * recalled is refused before the call when the limit is below the bound of an id and the engine has no JSON serializer
 * (a failure to store the id after the send would make every job retry send the message again), and stores the id as
 * a JSON object value when the engine has one. At the default limit of 2000 the id is a string variable.
 */
class StringVariableLimitDelegateTest {

    private static ProcessEngine build(String name, GcpPubSubConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/pubsub-limit-publish.bpmn")
                .deploy();
        return engine;
    }

    private static GcpPubSubConnectorPlugin plugin(Integer limit) {
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static String topicPath(String topic) {
        return "projects/" + EmulatorSupport.PROJECT + "/topics/" + topic;
    }

    @Test
    void anImmediatePublishIsRefusedBeforeTheCallWhenTheLimitIsBelowAnIdAndTheEngineHasNoJsonSerializer() {
        String topic = EmulatorSupport.createTopic("limit-refused");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-refused-sub", false);
        GcpPubSubConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("pubsub-limit-refused", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "pubsub-limit-publish",
                                    Variables.putValue("topic", topicPath(topic))
                                            .putValue("payload", "hi")
                                            .putValue("mode", "IMMEDIATE")))
                    .hasStackTraceContaining("Refused the GCP Pub/Sub operation 'pubsub' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 10")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 64 (at most 4000)");
            assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                    .as("nothing was published")
                    .isTrue();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anImmediatePublishStoresTheIdAsAJsonObjectValueWhenTheEngineCan() {
        String topic = EmulatorSupport.createTopic("limit-json");
        // the emulator numbers messages with a counter that starts at 1 per emulator instance: publish before the
        // subscription exists (so nobody receives them) until the next id is certain to have two characters
        for (int i = 0; i < 10; i++) {
            EmulatorSupport.publish(topic, "warm-up");
        }
        String subscription = EmulatorSupport.createSubscription(topic, "limit-json-sub", false);
        // the emulator's ids are short ("15"): a limit of 1 makes every id longer than the limit
        GcpPubSubConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("pubsub-limit-json", plugin, true);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "pubsub-limit-publish",
                            Variables.putValue("topic", topicPath(topic))
                                    .putValue("payload", "hi")
                                    .putValue("mode", "IMMEDIATE"));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "pubsubMessageId");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((String) stored.getValue()).length())
                    .as("longer than the limit of 1 (else it would be a string) and below the bound of 64")
                    .isBetween(2, 63);
            assertThat(EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20))
                            .get(0)
                            .getMessageId())
                    .isEqualTo(stored.getValue());
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anImmediatePublishKeepsTheIdAStringAtTheDefaultLimitWithoutASerializer() {
        String topic = EmulatorSupport.createTopic("limit-default");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-default-sub", false);
        GcpPubSubConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("pubsub-limit-default", plugin, false);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "pubsub-limit-publish",
                            Variables.putValue("topic", topicPath(topic))
                                    .putValue("payload", "hi")
                                    .putValue("mode", "IMMEDIATE"));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "pubsubMessageId");
            assertThat(stored).isInstanceOf(StringValue.class);
            assertThat(EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20))
                            .get(0)
                            .getMessageId())
                    .isEqualTo(stored.getValue());
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void theRegistryRefusesALimitOutsideOneTo4000(int limit) {
        assertThatThrownBy(() -> new GcpConnectionRegistry(
                        Map.of("gcp", EmulatorSupport.connectionConfig()),
                        null,
                        DeliveryFailureHandler.logging(),
                        limit))
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void theLimitCannotBeSetOnAPluginThatHasARegistry() {
        GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging(), 3000);
        try {
            GcpPubSubConnectorPlugin given = new GcpPubSubConnectorPlugin(registry);
            assertThat(given.getStringVariableLimit())
                    .as("the limit of the registry")
                    .isEqualTo(3000);
            assertThatThrownBy(() -> given.setStringVariableLimit(2500))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("must be set before the plugin creates its registry")
                    .hasMessageContaining("limit 3000");
        } finally {
            registry.close();
        }
        GcpPubSubConnectorPlugin started = EngineSupport.plugin();
        started.getRegistry();
        try {
            assertThatThrownBy(() -> started.setStringVariableLimit(2500))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("must be set before the plugin creates its registry");
            assertThat(started.getStringVariableLimit()).isEqualTo(2000);
        } finally {
            started.close();
        }
    }

    @Test
    void theDeliveryModeIsParsedLikeTheActionDoesSoAPaddedImmediateIsRefusedToo() {
        String topic = EmulatorSupport.createTopic("limit-padded");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-padded-sub", false);
        GcpPubSubConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("pubsub-limit-padded", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "pubsub-limit-publish",
                                    Variables.putValue("topic", topicPath(topic))
                                            .putValue("payload", "hi")
                                            .putValue("mode", " immediate ")))
                    .hasStackTraceContaining("Refused the GCP Pub/Sub operation 'pubsub' before the call");
            assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                    .as("nothing was published")
                    .isTrue();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anAfterCommitPublishIsNotRefusedBecauseItReturnsNoId() {
        String topic = EmulatorSupport.createTopic("limit-aftercommit");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-aftercommit-sub", false);
        GcpPubSubConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("pubsub-limit-aftercommit", plugin, false);
        try {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "pubsub-limit-publish",
                            Variables.putValue("topic", topicPath(topic))
                                    .putValue("payload", "hi")
                                    .putValue("mode", "AFTER_COMMIT"));

            assertThat(EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20)))
                    .hasSize(1);
        } finally {
            plugin.close();
            engine.close();
        }
    }
}
