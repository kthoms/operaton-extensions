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
 * A Connect event that no execution waits for: a running instance that holds the envelope id but is not at the catch
 * event gets 404 (redeliver) at every history level, unless it was correlated for that status already (200). For an
 * ended instance the 200 answer for a duplicate comes from the history (a historic variable instance of the envelope id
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

        /**
         * The instance holds the envelope id but is in a user task before the catch event: the event is not lost
         * (404, DocuSign redelivers), and the redelivery after the task correlates. Runtime state, so the same at every
         * history level.
         */
        @Test
        void anEventWhileTheInstanceIsInAUserTaskBeforeTheCatchEventIsRedeliveredNotAcknowledged() {
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "prepared.bpmn",
                            Bpmn.createExecutableProcess("prepared")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .userTask("prepare")
                                    .intermediateCatchEvent("waitPrepared")
                                    .message("docusign-envelope-completed")
                                    .userTask("archive")
                                    .endEvent()
                                    .done())
                    .deploy();
            String instance = engine.getRuntimeService()
                    .startProcessInstanceByKey("prepared", Map.of("docusignEnvelopeId", ENVELOPE))
                    .getId();
            DocusignConnectHandler handler = plugin.connectHandler();

            DocusignConnectHandler.Response early = deliver(handler, "envelope-completed");

            assertThat(early.status()).isEqualTo(404);
            assertThat(early.body()).contains("not_waiting");
            assertThat(engine.getRuntimeService().getVariable(instance, "docusignEnvelopeStatus"))
                    .isNull();

            engine.getTaskService()
                    .complete(engine.getTaskService()
                            .createTaskQuery()
                            .taskDefinitionKey("prepare")
                            .singleResult()
                            .getId());
            DocusignConnectHandler.Response redelivered = deliver(handler, "envelope-completed");

            assertThat(redelivered.status()).isEqualTo(200);
            assertThat(redelivered.body()).contains("correlated");
            assertThat(engine.getTaskService()
                            .createTaskQuery()
                            .taskDefinitionKey("archive")
                            .count())
                    .isOne();

            // still running (in "archive"), already correlated for this status: a duplicate, not a redelivery loop
            DocusignConnectHandler.Response duplicate = deliver(handler, "envelope-completed");
            assertThat(duplicate.status()).isEqualTo(200);
            assertThat(duplicate.body()).contains("duplicate");

            // a different status for the same running instance was never correlated: redelivered, not swallowed
            DocusignConnectHandler.Response other = deliver(handler, "envelope-voided");
            assertThat(other.status()).isEqualTo(404);
            assertThat(other.body()).contains("not_waiting");
        }

        /** An envelope id held below the process instance scope: the instance runs, so the event is not acknowledged. */
        @Test
        void anEventForAnEnvelopeIdHeldInAScopeOfARunningInstanceIsNotAcknowledged() {
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "scoped.bpmn",
                            Bpmn.createExecutableProcess("scoped")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .subProcess("scope")
                                    .embeddedSubProcess()
                                    .startEvent()
                                    .userTask("inside")
                                    .endEvent()
                                    .subProcessDone()
                                    .endEvent()
                                    .done())
                    .deploy();
            String instance = engine.getRuntimeService()
                    .startProcessInstanceByKey("scoped")
                    .getId();
            String scope = engine.getRuntimeService()
                    .createExecutionQuery()
                    .processInstanceId(instance)
                    .activityId("inside")
                    .singleResult()
                    .getId();
            engine.getRuntimeService().setVariableLocal(scope, "docusignEnvelopeId", ENVELOPE);

            DocusignConnectHandler.Response response = deliver(plugin.connectHandler(), "envelope-completed");

            assertThat(response.status()).isEqualTo(404);
        }

        /**
         * The race: the correlation found no subscription, then the instance reached the catch event. The state the
         * handler meets after its failed correlation is a subscription for the event's own status: 404, never
         * {@code not_awaited}, also when the instance awaits another outcome as well (an event-based gateway).
         */
        @Test
        void aSubscriptionForTheEventsOwnStatusAfterTheFailedCorrelationIsRedeliveredNotAcknowledged() {
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "gateway.bpmn",
                            Bpmn.createExecutableProcess("gateway")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .eventBasedGateway()
                                    .intermediateCatchEvent("onCompleted")
                                    .message("docusign-envelope-completed")
                                    .endEvent()
                                    .moveToLastGateway()
                                    .intermediateCatchEvent("onDeclined")
                                    .message("docusign-envelope-declined")
                                    .endEvent()
                                    .done())
                    .deploy();
            String both = engine.getRuntimeService()
                    .startProcessInstanceByKey("gateway", Map.of("docusignEnvelopeId", ENVELOPE))
                    .getId();
            DocusignConnectHandler handler = plugin.connectHandler();

            DocusignConnectHandler.Response raced =
                    handler.runningButNotWaiting("completed", ENVELOPE, "envelope-completed", List.of(both));
            assertThat(raced.status()).isEqualTo(404);
            assertThat(raced.body()).contains("not_waiting");

            // a plain waiter for the status itself: the same
            String plain = engine.getRuntimeService()
                    .startProcessInstanceByKey("waiter", Map.of("docusignEnvelopeId", ENVELOPE))
                    .getId();
            DocusignConnectHandler.Response plainRace =
                    handler.runningButNotWaiting("completed", ENVELOPE, "envelope-completed", List.of(plain));
            assertThat(plainRace.status()).isEqualTo(404);

            // an instance that awaits only other outcomes: still not_awaited (a redelivery cannot help)
            DocusignConnectHandler.Response declinedOnly =
                    handler.runningButNotWaiting("voided", ENVELOPE, "envelope-voided", List.of(plain));
            assertThat(declinedOnly.status()).isEqualTo(200);
            assertThat(declinedOnly.body()).contains("not_awaited");
        }

        private static DocusignConnectHandler.Response deliver(DocusignConnectHandler handler, String event) {
            byte[] body =
                    TestSupport.event(event, ENVELOPE, Instant.now().toString()).getBytes(StandardCharsets.UTF_8);
            return handler.handle(Map.of("X-DocuSign-Signature-1", List.of(TestSupport.sign(HMAC_KEY, body))), body);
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
    class WithoutHmacKeys extends AbstractEngineTest {

        @Override
        protected void customise(DocusignConfig config) {
            config.setConnectHmacKeys(List.of());
        }

        @Test
        void thereIsNoHandlerAndTheMessageNamesTheProperty() {
            assertThatThrownBy(plugin::connectHandler)
                    .isInstanceOf(DocusignException.class)
                    .hasMessageContaining("connect.hmac-keys");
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
