/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.HMAC_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Connect callbacks: signature, size, replay window, correlation, against a real engine. Rounds 1 and 2. */
class DocusignConnectHandlerTest extends AbstractEngineTest {

    private DocusignConnectHandler handler;

    @BeforeEach
    void deploy() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("waiter")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .intermediateCatchEvent("wait")
                .message("docusign-envelope-completed")
                .endEvent()
                .done();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("waiter.bpmn", model)
                .deploy();
        handler = plugin.connectHandler();
    }

    private ProcessInstance waiting(String envelopeId) {
        return engine.getRuntimeService().startProcessInstanceByKey("waiter", Map.of("docusignEnvelopeId", envelopeId));
    }

    private static String now() {
        return Instant.now().toString();
    }

    private DocusignConnectHandler.Response deliver(String key, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return handler.handle(Map.of("X-DocuSign-Signature-1", List.of(TestSupport.sign(key, bytes))), bytes);
    }

    @Test
    void aSignedCompletedEventCorrelatesToTheWaitingInstanceByEnvelopeId() {
        ProcessInstance mine = waiting(ENVELOPE);
        ProcessInstance other = waiting(TestSupport.uuid());

        DocusignConnectHandler.Response response =
                deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, now()));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).contains("correlated");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(mine.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(mine.getId())
                        .variableName("docusignEnvelopeStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("completed");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(other.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aRotatedKeyAndSeveralSignatureHeadersAreAccepted() {
        plugin.getConfig().setConnectHmacKeys(List.of("old-key", HMAC_KEY));
        DocusignConnectHandler rotating = new DocusignConnectHandler(
                engine.getRuntimeService(), engine.getHistoryService(), plugin.getConfig(), clock);
        waiting(ENVELOPE);
        byte[] body = TestSupport.event("envelope-completed", ENVELOPE, now()).getBytes(StandardCharsets.UTF_8);

        DocusignConnectHandler.Response response = rotating.handle(
                Map.of(
                        "x-docusign-signature-1",
                        List.of(TestSupport.sign("someone-elses", body)),
                        "X-DocuSign-Signature-2",
                        List.of(TestSupport.sign("old-key", body))),
                body);

        assertThat(response.status()).isEqualTo(200);
    }

    @Test
    void declinedAndVoidedEventsUseTheirOwnMessage() {
        // the waiter only waits for 'completed': declined finds no execution; the instance is at the catch event of
        // another outcome of this envelope, so a redelivery cannot help: acknowledged, not correlated
        ProcessInstance instance = waiting(ENVELOPE);
        DocusignConnectHandler.Response declined =
                deliver(HMAC_KEY, TestSupport.event("envelope-declined", ENVELOPE, now()));
        assertThat(declined.status()).isEqualTo(200);
        assertThat(declined.body()).contains("not_awaited");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignEnvelopeStatus"))
                .isNull();
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void otherEventsAreAcknowledgedAndIgnored() {
        waiting(ENVELOPE);
        DocusignConnectHandler.Response response =
                deliver(HMAC_KEY, TestSupport.event("envelope-sent", ENVELOPE, now()));
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).contains("ignored");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(1);
    }

    @Test
    void anEnvelopeNoInstanceHoldsIsAnswered404SoThatDocusignRedelivers() {
        DocusignConnectHandler.Response response =
                deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, now()));
        assertThat(response.status()).isEqualTo(404);
        assertThat(response.body()).contains("unknown_envelope");
    }

    @Test
    void anEventNeverStartsAProcessWithAMessageStartEventOfTheSameName() {
        BpmnModelInstance starter = Bpmn.createExecutableProcess("started-by-docusign")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .message("docusign-envelope-completed")
                .userTask()
                .endEvent()
                .done();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("started-by-docusign.bpmn", starter)
                .deploy();

        DocusignConnectHandler.Response response =
                deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, now()));

        assertThat(response.status()).isEqualTo(404);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("started-by-docusign")
                        .count())
                .isZero();
    }

    @Test
    void aRedeliveryAfterTheInstanceFinishedIsADuplicate() {
        waiting(ENVELOPE);
        String body = TestSupport.event("envelope-completed", ENVELOPE, now());
        assertThat(deliver(HMAC_KEY, body).status()).isEqualTo(200);
        DocusignConnectHandler.Response again = deliver(HMAC_KEY, body);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body()).contains("duplicate");
    }

    // ---- round 2: bad input

    @Test
    void aMissingSignatureIs401AndNothingIsCorrelated() {
        ProcessInstance instance = waiting(ENVELOPE);
        byte[] body = TestSupport.event("envelope-completed", ENVELOPE, now()).getBytes(StandardCharsets.UTF_8);

        assertThat(handler.handle(Map.of(), body).status()).isEqualTo(401);
        assertThat(handler.handle(Map.of("X-DocuSign-Signature-1", List.of(" ")), body)
                        .status())
                .isEqualTo(401);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aWrongOrMalformedSignatureIs403() {
        ProcessInstance instance = waiting(ENVELOPE);
        String body = TestSupport.event("envelope-completed", ENVELOPE, now());

        assertThat(deliver("wrong-key", body).status()).isEqualTo(403);
        assertThat(handler.handle(
                                Map.of("X-DocuSign-Signature-1", List.of("%%%not base64%%%")),
                                body.getBytes(StandardCharsets.UTF_8))
                        .status())
                .isEqualTo(403);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aBodyChangedAfterSigningIsRefused() {
        waiting(ENVELOPE);
        String body = TestSupport.event("envelope-completed", ENVELOPE, now());
        String signature = TestSupport.sign(HMAC_KEY, body.getBytes(StandardCharsets.UTF_8));
        byte[] tampered = body.replace(ENVELOPE, TestSupport.uuid()).getBytes(StandardCharsets.UTF_8);

        assertThat(handler.handle(Map.of("X-DocuSign-Signature-1", List.of(signature)), tampered)
                        .status())
                .isEqualTo(403);
    }

    @Test
    void aStaleDeliveryIsRefusedEvenWithAValidSignature() {
        waiting(ENVELOPE);
        String old = Instant.now().minus(Duration.ofHours(25)).toString();
        DocusignConnectHandler.Response response =
                deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, old));
        assertThat(response.status()).isEqualTo(403);
        assertThat(response.body()).contains("stale_delivery");

        String recent = Instant.now().minus(Duration.ofHours(23)).toString();
        assertThat(deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, recent))
                        .status())
                .isEqualTo(200);
    }

    @Test
    void theReplayWindowIsExactToTheSecondInThePastAndFiveMinutesInTheFuture() {
        Instant t = Instant.parse("2026-12-23T12:00:00Z");
        handler = new DocusignConnectHandler(
                engine.getRuntimeService(),
                engine.getHistoryService(),
                plugin.getConfig(),
                java.time.Clock.fixed(t, java.time.ZoneOffset.UTC));
        Duration tolerance = plugin.getConfig().getConnectTolerance();
        Duration skew = DocusignConnectHandler.FUTURE_SKEW;
        assertThat(skew).isEqualTo(Duration.ofMinutes(5));
        // ignored events (no correlation) still pass the window check: 200 'ignored' against 403 'stale_delivery'
        assertThat(window(t.minus(tolerance))).isEqualTo(200);
        assertThat(window(t.minus(tolerance).minusSeconds(1))).isEqualTo(403);
        assertThat(window(t.plus(skew))).isEqualTo(200);
        assertThat(window(t.plus(skew).plusSeconds(1))).isEqualTo(403);
        assertThat(window(t.plus(tolerance))).isEqualTo(403);
    }

    private int window(Instant generated) {
        return deliver(HMAC_KEY, TestSupport.event("recipient-sent", ENVELOPE, generated.toString()))
                .status();
    }

    @Test
    void aToleranceOfZeroWithTheAllowReplayOptInTurnsTheReplayCheckOff() {
        plugin.getConfig().setConnectTolerance(Duration.ZERO);
        plugin.getConfig().setConnectAllowReplay(true);
        handler = new DocusignConnectHandler(
                engine.getRuntimeService(), engine.getHistoryService(), plugin.getConfig(), clock);
        waiting(ENVELOPE);
        assertThat(deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, "2020-01-01T00:00:00Z"))
                        .status())
                .isEqualTo(200);
    }

    @Test
    void aToleranceOfZeroWithoutTheOptInRefusesTheHandler() {
        plugin.getConfig().setConnectTolerance(Duration.ZERO);
        assertThatThrownBy(() -> new DocusignConnectHandler(
                        engine.getRuntimeService(), engine.getHistoryService(), plugin.getConfig(), clock))
                .hasMessageContaining("set connect.allow-replay=true");
    }

    @Test
    void theBodyLimitIsExactToTheByte() {
        plugin.getConfig().setConnectMaxBodyBytes(2048);
        handler = new DocusignConnectHandler(
                engine.getRuntimeService(), engine.getHistoryService(), plugin.getConfig(), clock);
        String base = TestSupport.event("envelope-sent", ENVELOPE, now());
        String padding = " ".repeat(2048 - base.length());
        String atLimit = base + padding;
        assertThat(atLimit.getBytes(StandardCharsets.UTF_8)).hasSize(2048);

        assertThat(deliver(HMAC_KEY, atLimit).status()).isEqualTo(200);
        assertThat(deliver(HMAC_KEY, atLimit + " ").status()).isEqualTo(413);
    }

    @Test
    void invalidJsonAndInvalidFieldsAreRefusedAfterTheSignatureCheck() {
        assertThat(deliver(HMAC_KEY, "not json").status()).isEqualTo(400);
        assertThat(deliver(HMAC_KEY, "[]").status()).isEqualTo(400);
        assertThat(deliver(HMAC_KEY, "{\"generatedDateTime\":\"" + now() + "\"}")
                        .status())
                .isEqualTo(400);
        assertThat(deliver(HMAC_KEY, "{\"event\":\"envelope-completed\"}").status())
                .isEqualTo(400);
        assertThat(deliver(HMAC_KEY, TestSupport.event("envelope-completed", "../x", now()))
                        .status())
                .isEqualTo(400);
        assertThat(deliver(HMAC_KEY, "{\"event\":\"envelope-completed\",\"generatedDateTime\":\"yesterday\"}")
                        .status())
                .isEqualTo(400);
        // deeply nested JSON is refused by the parser's depth cap, not a stack overflow
        assertThat(deliver(HMAC_KEY, "[".repeat(10_000)).status()).isEqualTo(400);
    }

    @Test
    void anEngineFailureInTheCorrelationIsA500AndNothingIsCommitted() {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "failing.bpmn",
                        Bpmn.createExecutableProcess("failingAfterWait")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .intermediateCatchEvent("waitFailing")
                                .message("docusign-envelope-completed")
                                .serviceTask("syncStep") // no asyncBefore: runs inside the correlation
                                .operatonExpression("${noSuchBean.run()}")
                                .endEvent()
                                .done())
                .deploy();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("failingAfterWait", Map.of("docusignEnvelopeId", ENVELOPE));

        DocusignConnectHandler.Response response =
                deliver(HMAC_KEY, TestSupport.event("envelope-completed", ENVELOPE, now()));

        assertThat(response.status()).isEqualTo(500);
        assertThat(response.body()).contains("engine_failure");
        // rolled back: the instance still waits, and the status was not set
        assertThat(engine.getRuntimeService()
                        .createEventSubscriptionQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignEnvelopeStatus"))
                .isNull();
    }

    @Test
    void connectNeedsAtLeastOneKey() {
        DocusignConfig noKeys = TestSupport.config(server);
        noKeys.setConnectHmacKeys(List.of());
        assertThatThrownBy(() -> new DocusignConnectHandler(
                        engine.getRuntimeService(), engine.getHistoryService(), noKeys, clock))
                .hasMessageContaining("HMAC key");
        DocusignConfig blank = TestSupport.config(server);
        blank.setConnectHmacKeys(List.of(" "));
        assertThatThrownBy(() -> blank.validate()).hasMessageContaining("empty key");
    }
}
