/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The message name {@code both-events} is used by a message start event (process {@code both-by-message}) and by an
 * intermediate catch event (process {@code both-waiting}). A correlating subscription must reach only the catch event;
 * the engine would otherwise fall back to the start event when no instance waits. The handler is exercised directly on
 * an embedded engine: no Pub/Sub is involved in the correlation.
 */
@Deployment(resources = "bpmn/both-events.bpmn")
class MessageHandlerBothEventsTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static final InboundSubscription CORRELATE = InboundSubscription.builder("both")
            .subscription("sub")
            .correlateMessage("both-events")
            .businessKey("$.key")
            .build();

    private static InboundMessage message(String body) {
        return new InboundMessage("projects/p/subscriptions/sub", "id-1", body, Map.of(), null, Instant.now());
    }

    private long instances(String key) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(key)
                .count();
    }

    @Test
    void aMessageForAWaitingInstanceReachesTheCatchEvent() {
        RuntimeService runtime = engine.getRuntimeService();
        ProcessInstance waiting = runtime.startProcessInstanceByKey("both-waiting", "k1");

        new MessageHandler(CORRELATE, runtime, 2000, (ProcessEngineConfigurationImpl)
                        engine.getProcessEngine().getProcessEngineConfiguration())
                .handle(message("{\"key\":\"k1\"}"));

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isZero();
        assertThat(instances("both-by-message")).isZero();
    }

    @Test
    void aMessageWithoutAWaitingInstanceFailsAndDoesNotStartAProcessThroughTheStartEvent() {
        RuntimeService runtime = engine.getRuntimeService();
        MessageHandler handler = new MessageHandler(CORRELATE, runtime, 2000, (ProcessEngineConfigurationImpl)
                engine.getProcessEngine().getProcessEngineConfiguration());

        assertThatThrownBy(() -> handler.handle(message("{\"key\":\"unknown\"}")))
                .isInstanceOf(MismatchingMessageCorrelationException.class);

        assertThat(instances("both-by-message")).isZero();
    }

    @Test
    void theConsumerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        // an engine with another builder class cannot be built from the supported versions, so the runtime service
        // is a stand-in that returns a foreign builder; nothing else of the engine is called
        MessageCorrelationBuilder foreign = (MessageCorrelationBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {MessageCorrelationBuilder.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        RuntimeService foreignRuntime = (RuntimeService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("createMessageCorrelation")) {
                        return foreign;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });

        assertThatThrownBy(() -> new MessageHandler(CORRELATE, foreignRuntime, 2000, (ProcessEngineConfigurationImpl)
                                engine.getProcessEngine().getProcessEngineConfiguration())
                        .verifyEngine())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("can be restricted to waiting executions");
    }
}
