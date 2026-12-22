/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusConnectorPlugin;
import io.github.kthoms.operaton.connector.azureservicebus.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureservicebus.EngineSupport;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * CFG-9 for the receiver end to end against the Service Bus emulator, on an engine with Spin JSON and the default
 * string-variable-limit of 2000: a mapped text of 2000 characters is a String variable, one of 2001 a JSON object
 * value that reads back as the same String, and the message is completed in both cases. It reuses the two queues
 * of {@link InboundTest} (they are empty after each test; the emulator accepts at most 50 entities).
 */
class StringVariableLimitInboundEmulatorTest {

    static final AzureServiceBusConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN, true);

    @AfterEach
    void stopConsumers() {
        PLUGIN.stopConsumers();
    }

    @ParameterizedTest(name = "a mapped text of {0} characters with the default limit 2000")
    @ValueSource(ints = {2000, 2001})
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aMappedTextUpToTheLimitIsAStringAndOneMoreAJsonObjectValueThatReadsBackTheSame(int length) {
        String queue = "in-var-" + length;
        String key = "o-spin-" + length;
        String text = "x".repeat(length);
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .connection("azure")
                .queue(queue)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("note", "$.note")
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());

        EmulatorSupport.sendToQueue(queue, "{\"orderId\":\"" + key + "\",\"note\":\"" + text + "\"}");

        await().atMost(Duration.ofSeconds(30)).until(() -> instance(key) != null);
        ProcessInstance instance = instance(key);
        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "note");
        if (length <= 2000) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(text);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "note"))
                .isEqualTo(text);
        assertThat(EmulatorSupport.queueStaysEmpty(queue, Duration.ofSeconds(5)))
                .as("the message was completed, not redelivered")
                .isTrue();
    }

    private ProcessInstance instance(String key) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(key)
                .singleResult();
    }
}
