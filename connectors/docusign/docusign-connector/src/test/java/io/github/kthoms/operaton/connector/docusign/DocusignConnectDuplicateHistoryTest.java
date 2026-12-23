/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.HMAC_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.model.bpmn.Bpmn;

/**
 * The 200 answer for a duplicate Connect event comes from the history (a historic variable instance of the envelope id
 * variable), which the engine writes at history level {@code audit} and {@code full} only; at {@code activity} and
 * {@code none} a duplicate is answered with 404. The documented behaviour per history level, and the check of the engine's builder when the handler is
 * built.
 */
class DocusignConnectDuplicateHistoryTest {

    /** Deliver, finish the instance, deliver again: the second answer depends on what the history kept. */
    abstract static class Base extends AbstractEngineTest {

        abstract int answerToTheSecondDelivery();

        abstract String resultOfTheSecondDelivery();

        @BeforeEach
        void deploy() {
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "waiter.bpmn",
                            Bpmn.createExecutableProcess("waiter")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .intermediateCatchEvent("wait")
                                    .message("docusign-envelope-completed")
                                    .endEvent()
                                    .done())
                    .deploy();
        }

        @Test
        void aSecondDeliveryAfterTheInstanceFinished() {
            engine.getRuntimeService().startProcessInstanceByKey("waiter", Map.of("docusignEnvelopeId", ENVELOPE));
            DocusignConnectHandler handler = plugin.connectHandler();
            byte[] body = TestSupport.event(
                            "envelope-completed", ENVELOPE, Instant.now().toString())
                    .getBytes(StandardCharsets.UTF_8);
            Map<String, List<String>> headers =
                    Map.of("X-DocuSign-Signature-1", List.of(TestSupport.sign(HMAC_KEY, body)));

            DocusignConnectHandler.Response first = handler.handle(headers, body);
            DocusignConnectHandler.Response second = handler.handle(headers, body);

            assertThat(first.status()).isEqualTo(200);
            assertThat(first.body()).contains("correlated");
            assertThat(second.status()).isEqualTo(answerToTheSecondDelivery());
            assertThat(second.body()).contains(resultOfTheSecondDelivery());
        }
    }

    @Nested
    class HistoryFull extends Base {
        @Override
        protected String historyLevel() {
            return "full";
        }

        @Override
        int answerToTheSecondDelivery() {
            return 200;
        }

        @Override
        String resultOfTheSecondDelivery() {
            return "duplicate";
        }
    }

    @Nested
    class HistoryAudit extends Base {
        @Override
        protected String historyLevel() {
            return "audit";
        }

        @Override
        int answerToTheSecondDelivery() {
            return 200;
        }

        @Override
        String resultOfTheSecondDelivery() {
            return "duplicate";
        }
    }

    @Nested
    class HistoryActivity extends Base {
        @Override
        protected String historyLevel() {
            return "activity";
        }

        @Override
        int answerToTheSecondDelivery() {
            return 404;
        }

        @Override
        String resultOfTheSecondDelivery() {
            return "unknown_envelope";
        }
    }

    @Nested
    class HistoryNone extends Base {
        @Override
        protected String historyLevel() {
            return "none";
        }

        @Override
        int answerToTheSecondDelivery() {
            return 404;
        }

        @Override
        String resultOfTheSecondDelivery() {
            return "unknown_envelope";
        }
    }

    @Nested
    class Construction extends AbstractEngineTest {

        @Test
        void anEngineWhoseCorrelationBuilderCannotBeRestrictedToExecutionsStopsTheHandlerAtConstruction() {
            MessageCorrelationBuilder foreign = (MessageCorrelationBuilder) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[] {MessageCorrelationBuilder.class},
                    (proxy, method, args) -> {
                        throw new AssertionError("not expected: " + method);
                    });
            RuntimeService runtime = (RuntimeService) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                        if (method.getName().equals("createMessageCorrelation")) {
                            return foreign;
                        }
                        throw new AssertionError("not expected: " + method);
                    });

            assertThatThrownBy(() -> new DocusignConnectHandler(runtime, engine.getHistoryService(), config, clock))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("MessageCorrelationBuilderImpl")
                    .hasMessageContaining("waiting executions");
        }

        @Test
        void theEnginesOwnBuilderIsAccepted() {
            HistoryService history = engine.getHistoryService();
            assertThat(new DocusignConnectHandler(engine.getRuntimeService(), history, config, clock))
                    .isNotNull();
        }
    }
}
