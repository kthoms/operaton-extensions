/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.camel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.util.Map;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The message name {@code both-events} is used by a message start event (process {@code both-by-message}) and by an
 * intermediate catch event (process {@code both-waiting}). An exchange that names a target must reach only the catch
 * event; the engine would otherwise fall back to the start event when no instance waits.
 */
class CamelMessageBothEventsTest {

    static final CamelEngine CE = new CamelEngine();

    @RegisterExtension
    static ProcessEngineExtension engine = CE.extension;

    private static final String MESSAGE = "<message id=\"m\" name=\"both-events\"/>";

    ProducerTemplate template;
    RuntimeService runtime;

    @BeforeEach
    void start() throws Exception {
        CE.start(new RouteBuilder() {
            @Override
            public void configure() {
                from("direct:message").to("operaton-bpm:message?messageName=both-events");
                from("direct:message-corr")
                        .to("operaton-bpm:message?messageName=both-events&correlationKeyName=orderId");
            }
        });
        template = CE.camel.createProducerTemplate();
        runtime = CE.engine().getRuntimeService();
        CE.deploy("both-waiting", MESSAGE, """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="catch"/>
                <intermediateCatchEvent id="catch"><messageEventDefinition id="md" messageRef="m"/></intermediateCatchEvent>
                <sequenceFlow id="f2" sourceRef="catch" targetRef="end"/>
                <endEvent id="end"/>
                """);
        CE.deploy("both-by-message", MESSAGE, """
                <startEvent id="start"><messageEventDefinition id="md" messageRef="m"/></startEvent>
                <sequenceFlow id="f1" sourceRef="start" targetRef="waitTask"/>
                <receiveTask id="waitTask"/>
                """);
    }

    @AfterEach
    void cleanUp() throws Exception {
        template.close();
        CE.cleanUp();
    }

    @AfterAll
    static void stop() throws Exception {
        CE.stop();
    }

    private long instances(String key) {
        return runtime.createProcessInstanceQuery().processDefinitionKey(key).count();
    }

    @Test
    void aBusinessKeyReachesTheWaitingInstanceOnly() {
        ProcessInstance waiting = runtime.startProcessInstanceByKey("both-waiting", "k1");

        template.requestBodyAndHeader("direct:message", Map.of("paid", 1), "CamelOperatonBpmBusinessKey", "k1");

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isZero();
        assertThat(instances("both-by-message")).isZero();
    }

    @Test
    void aBusinessKeyWithoutAWaitingInstanceFailsInsteadOfStartingThroughTheStartEvent() {
        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:message", Map.of("x", 1), "CamelOperatonBpmBusinessKey", "k2"))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(MismatchingMessageCorrelationException.class);
        assertThat(instances("both-by-message")).isZero();
    }

    @Test
    void aCorrelationKeyWithoutAWaitingInstanceFailsInsteadOfStartingThroughTheStartEvent() {
        runtime.startProcessInstanceByKey("both-waiting", Map.of("orderId", "o-1"));

        assertThatThrownBy(() -> template.sendBodyAndHeader(
                        "direct:message-corr", Map.of("x", 1), "CamelOperatonBpmCorrelationKey", "o-unknown"))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(MismatchingMessageCorrelationException.class);
        assertThat(instances("both-by-message")).isZero();
        assertThat(instances("both-waiting")).isEqualTo(1);
    }

    @Test
    void aProcessInstanceIdWithoutAMatchFailsInsteadOfStartingThroughTheStartEvent() {
        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:message", Map.of("x", 1), "CamelOperatonBpmProcessInstanceId", "no-such-instance"))
                .isInstanceOf(CamelExecutionException.class);
        assertThat(instances("both-by-message")).isZero();
    }

    @Test
    void anExchangeWithoutATargetStillStartsThroughTheStartEvent() {
        template.requestBody("direct:message", Map.of("orderId", "o-9"));

        assertThat(instances("both-by-message")).isEqualTo(1);
    }

    @Test
    void theRouteRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() throws Exception {
        // an engine with another builder class cannot be built from the supported versions, so the engine here is a
        // stand-in whose runtime service returns a foreign builder; nothing else of the engine is called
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
        ProcessEngine foreignEngine = (ProcessEngine) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ProcessEngine.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getRuntimeService")) {
                        return foreignRuntime;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        try (DefaultCamelContext context = new DefaultCamelContext()) {
            context.addComponent("operaton-bpm", new OperatonBpmComponent(foreignEngine));
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:x").to("operaton-bpm:message?messageName=both-events");
                }
            });
            assertThatThrownBy(context::start).hasStackTraceContaining("can be restricted to waiting executions");
        }
    }
}
