/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awssqssns.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureHandler;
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
 * The string-variable-limit of the outbound delegate inside a real engine (H2, Spin JSON) against SQS (LocalStack). An
 * {@code IMMEDIATE} send returns a message id; the limit bounds how that id is stored. A send that cannot be
 * recalled is refused before the call when the limit is below the bound of an id and the engine has no JSON serializer
 * (a failure to store the id after the send would make every job retry send the message again), and stores the id as
 * a JSON object value when the engine has one. At the default limit of 2000 the id is a string variable.
 */
class StringVariableLimitDelegateTest {

    private static ProcessEngine build(String name, AwsSqsSnsConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/sqs-limit-send.bpmn")
                .deploy();
        return engine;
    }

    private static AwsSqsSnsConnectorPlugin plugin(Integer limit) {
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    @Test
    void anImmediateSendIsRefusedBeforeTheCallWhenTheLimitIsBelowAnIdAndTheEngineHasNoJsonSerializer() {
        String url = LocalStackSupport.createQueue("limit-refused");
        AwsSqsSnsConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("sqs-limit-refused", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "sqs-limit-send",
                                    Variables.putValue("queue", url)
                                            .putValue("payload", "hi")
                                            .putValue("mode", "IMMEDIATE")))
                    .hasStackTraceContaining("Refused the AWS SQS/SNS operation 'sqs' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 10")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 64 (at most 4000)");
            assertThat(LocalStackSupport.peek(url, java.time.Duration.ofSeconds(2)))
                    .as("nothing was sent")
                    .isEmpty();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anImmediateSendStoresTheIdAsAJsonObjectValueWhenTheEngineCan() {
        String url = LocalStackSupport.createQueue("limit-json");
        AwsSqsSnsConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("sqs-limit-json", plugin, true);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-limit-send",
                            Variables.putValue("queue", url)
                                    .putValue("payload", "hi")
                                    .putValue("mode", "IMMEDIATE"));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "sqsMessageId");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((String) stored.getValue()).length())
                    .as("a UUID, below the bound of 64")
                    .isEqualTo(36);
            assertThat(LocalStackSupport.drain(url, 1).get(0).messageId()).isEqualTo(stored.getValue());
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anImmediateSendKeepsTheIdAStringAtTheDefaultLimitWithoutASerializer() {
        String url = LocalStackSupport.createQueue("limit-default");
        AwsSqsSnsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("sqs-limit-default", plugin, false);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-limit-send",
                            Variables.putValue("queue", url)
                                    .putValue("payload", "hi")
                                    .putValue("mode", "IMMEDIATE"));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "sqsMessageId");
            assertThat(stored).isInstanceOf(StringValue.class);
            assertThat(LocalStackSupport.drain(url, 1).get(0).messageId()).isEqualTo(stored.getValue());
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void theRegistryRefusesALimitOutsideOneTo4000(int limit) {
        assertThatThrownBy(() -> new AwsConnectionRegistry(
                        Map.of("aws", LocalStackSupport.connectionConfig()),
                        null,
                        DeliveryFailureHandler.logging(),
                        new AfterCommitDispatcher(),
                        limit))
                .isInstanceOf(AwsSqsSnsException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void theLimitCannotBeSetOnAPluginThatHasARegistry() {
        AwsConnectionRegistry registry = new AwsConnectionRegistry(
                Map.of("aws", LocalStackSupport.connectionConfig()),
                null,
                DeliveryFailureHandler.logging(),
                new AfterCommitDispatcher(),
                3000);
        try {
            AwsSqsSnsConnectorPlugin given = new AwsSqsSnsConnectorPlugin(registry);
            assertThat(given.getStringVariableLimit())
                    .as("the limit of the registry")
                    .isEqualTo(3000);
            assertThatThrownBy(() -> given.setStringVariableLimit(2500))
                    .isInstanceOf(AwsSqsSnsException.class)
                    .hasMessageContaining("must be set before the plugin creates its registry")
                    .hasMessageContaining("limit 3000");
        } finally {
            registry.close();
        }
        AwsSqsSnsConnectorPlugin started = EngineSupport.plugin();
        started.getRegistry();
        try {
            assertThatThrownBy(() -> started.setStringVariableLimit(2500))
                    .isInstanceOf(AwsSqsSnsException.class)
                    .hasMessageContaining("must be set before the plugin creates its registry");
            assertThat(started.getStringVariableLimit()).isEqualTo(2000);
        } finally {
            started.close();
        }
    }

    @Test
    void theDeliveryModeIsParsedLikeTheActionDoesSoAPaddedImmediateIsRefusedToo() {
        String url = LocalStackSupport.createQueue("limit-padded");
        AwsSqsSnsConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("sqs-limit-padded", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "sqs-limit-send",
                                    Variables.putValue("queue", url)
                                            .putValue("payload", "hi")
                                            .putValue("mode", " immediate ")))
                    .hasStackTraceContaining("Refused the AWS SQS/SNS operation 'sqs' before the call");
            assertThat(LocalStackSupport.peek(url, java.time.Duration.ofSeconds(2)))
                    .as("nothing was sent")
                    .isEmpty();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anAfterCommitSendIsNotRefusedBecauseItReturnsNoId() {
        String url = LocalStackSupport.createQueue("limit-aftercommit");
        AwsSqsSnsConnectorPlugin plugin = plugin(10);
        ProcessEngine engine = build("sqs-limit-aftercommit", plugin, false);
        try {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-limit-send",
                            Variables.putValue("queue", url)
                                    .putValue("payload", "hi")
                                    .putValue("mode", "AFTER_COMMIT"));

            assertThat(LocalStackSupport.drain(url, 1)).hasSize(1);
        } finally {
            plugin.close();
            engine.close();
        }
    }
}
