/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.internal.Forms;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.provider.TestSignatures;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * A process that uses the delivery status message {@code SmsDeliveryStatus} as a message START event exists next to
 * the processes that wait for it. A callback is correlated with a process instance id, and the engine starts a process
 * through a start event of the same name when that instance no longer waits (it ended, or the reference is stale or
 * unknown). A callback must only ever reach the waiting instance.
 */
class SmsStatusStartEventTest extends AbstractSmsEngineTest {

    private static final String TO = "+4915112345678";
    private static final String TWILIO_MESSAGES =
            "/2010-04-01/Accounts/" + TestProviders.TWILIO_ACCOUNT_SID + "/Messages.json";

    @BeforeEach
    void deployModels() {
        deploy("sms-roundtrip", "sms-status-start");
    }

    private static long startedByStatus() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("sms-status-start")
                .count();
    }

    private static CallbackRequest vonageReceipt(String reference) {
        Map<String, String> receipt = new TreeMap<>(Map.of(
                "msisdn", "4915112345678",
                "to", "AcmeClinic",
                "messageId", "V-77",
                "status", "delivered",
                "client-ref", reference,
                "timestamp", Long.toString(Instant.now().getEpochSecond())));
        receipt.put("sig", TestSignatures.vonage("sha256", TestProviders.VONAGE_SIGNATURE_SECRET, receipt));
        return new CallbackRequest(
                "vonage",
                "POST",
                Map.of("Content-Type", List.of("application/json")),
                null,
                Json.write(new LinkedHashMap<>(receipt)));
    }

    private static CallbackRequest twilioCallback(String reference) {
        String statusCallback = TestProviders.callbackUrl("twilio") + "?ref=" + Forms.encode(reference);
        Map<String, String> fields = new LinkedHashMap<>(Map.of(
                "MessageSid", "SM9", "MessageStatus", "delivered", "AccountSid", TestProviders.TWILIO_ACCOUNT_SID));
        String body = Forms.encode(fields);
        return new CallbackRequest(
                "twilio",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/x-www-form-urlencoded"),
                        "X-Twilio-Signature",
                                List.of(TestSignatures.twilio(TestProviders.TWILIO_AUTH_TOKEN, statusCallback, body))),
                "ref=" + Forms.encode(reference),
                body);
    }

    @Test
    void aReplayedCallbackOfAnEndedInstanceStartsNoProcessThroughTheStartEvent() {
        WIREMOCK.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message-count\":\"1\",\"messages\":[{\"to\":\"4915112345678\","
                                + "\"message-id\":\"V-77\",\"status\":\"0\"}]}")));
        ProcessInstance instance = start("sms-roundtrip", "cfg", "vonage", "to", TO, "text", "Hi", "mode", "IMMEDIATE");
        String reference = (String) historic(instance, "smsReference");
        assertThat(handler().handle(vonageReceipt(reference)).status()).isEqualTo(200);
        assertThat(ended(instance)).isTrue();

        // a handler that remembers nothing (another node, or after a restart): the engine state decides
        SmsCallbackHandler other = handler();
        assertThat(other.handle(vonageReceipt(reference)).status()).isEqualTo(200);
        assertThat(startedByStatus()).isZero();
    }

    @Test
    void aSignedCallbackForAnUnknownInstanceIsRefusedAndStartsNoProcess() {
        String unknown = "no-such-instance:" + SmsReference.DEFAULT_STATUS_MESSAGE + ":0123456789abcdef";

        assertThat(handler().handle(twilioCallback(unknown)).status()).isEqualTo(409);

        assertThat(startedByStatus()).isZero();
    }

    @Test
    void aWaitingInstanceIsStillCorrelated() {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(201).withBody("{\"sid\":\"SM9\",\"status\":\"queued\"}")));
        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Hi");

        assertThat(handler()
                        .handle(twilioCallback((String) historic(instance, "smsReference")))
                        .status())
                .isEqualTo(200);

        assertThat(ended(instance)).isTrue();
        assertThat(startedByStatus()).isZero();
    }

    @Test
    void theHandlerRefusesToBeBuiltOnAnEngineWithAnotherCorrelationBuilder() {
        // an engine with another builder class cannot be built from the supported versions, so the runtime service
        // is a stand-in whose correlation builder is foreign; nothing else of it is called by the check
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
                    return switch (method.getName()) {
                        case "getRuntimeService" -> foreignRuntime;
                        case "getHistoryService" -> engine.getProcessEngine().getHistoryService();
                        default ->
                            throw new UnsupportedOperationException("not part of this test: " + method.getName());
                    };
                });

        assertThatThrownBy(() -> new SmsCallbackHandler(foreignEngine, registry()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("can be restricted to waiting executions");
    }
}
