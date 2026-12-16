/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHttpServer;
import io.github.kthoms.operaton.connector.sms.internal.Forms;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.provider.TestSignatures;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.LoggerFactory;

/**
 * Callbacks correlate only into the wait the sender recorded: a late status of an earlier SMS, a made-up nonce,
 * another message name or an unsigned receipt matches nothing; oversized fields, unknown names, log forging and slow
 * clients are refused.
 */
class SmsCallbackBindingTest extends AbstractSmsEngineTest {

    private static final String TO = "+4915112345678";

    @BeforeEach
    void deployModels() {
        deploy("sms-resend", "await-payment", "sms-roundtrip");
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"gw-1\",\"status\":\"queued\"}")));
        WIREMOCK.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"message-count\":\"1\",\"messages\":[{\"message-id\":\"V-1\",\"status\":\"0\"}]}")));
    }

    private static CallbackRequest gatewayCallback(Map<String, Object> fields) {
        String body = Json.write(fields);
        return new CallbackRequest(
                "gateway",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/json"),
                        "X-Sms-Signature",
                                List.of(TestSignatures.gateway(TestProviders.GATEWAY_CALLBACK_SECRET, body))),
                null,
                body);
    }

    private static CallbackRequest gatewayCallback(String reference, String status) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("reference", reference);
        fields.put("messageId", "gw-1");
        fields.put("status", status);
        return gatewayCallback(fields);
    }

    private static boolean waitsAt(ProcessInstance instance, String activityId) {
        return engine.getRuntimeService()
                        .createExecutionQuery()
                        .processInstanceId(instance.getId())
                        .activityId(activityId)
                        .count()
                > 0;
    }

    @Test
    void lateStatusOfAnEarlierSendDoesNotSatisfyTheWaitForALaterOne() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("sms-resend");
        String first = (String) variable(instance, "sentReference");
        SmsCallbackHandler handler = handler();

        assertThat(handler.handle(gatewayCallback(first, "failed")).status()).isEqualTo(200);
        String second = (String) variable(instance, "sentReference");
        assertThat(second).isNotEqualTo(first).startsWith(instance.getId() + ":SmsDeliveryStatus:");
        assertThat(waitsAt(instance, "awaitStatus")).isTrue();

        // a late "delivered" of the first SMS, signed by the gateway, on this node and on another one
        SmsCallbackHandler.Response late = handler.handle(gatewayCallback(first, "delivered"));
        assertThat(late.status()).isEqualTo(200);
        assertThat(late.body()).contains("duplicate");
        SmsCallbackHandler.Response lateElsewhere = handler().handle(gatewayCallback(first, "delivered"));
        assertThat(lateElsewhere.status()).isEqualTo(200);
        assertThat(lateElsewhere.body()).contains("duplicate");
        assertThat(ended(instance))
                .as("the wait for the second SMS is still open")
                .isFalse();
        assertThat(waitsAt(instance, "awaitStatus")).isTrue();

        assertThat(handler.handle(gatewayCallback(second, "delivered")).body()).contains("correlated");
        assertThat(ended(instance)).isTrue();
    }

    @Test
    void madeUpNonceForTheWaitingInstanceMatchesNothing() {
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        String madeUp = instance.getId() + ":SmsDeliveryStatus:0123456789abcdef";

        SmsCallbackHandler.Response response = handler().handle(gatewayCallback(madeUp, "delivered"));

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.body()).contains("not_waiting");
        assertThat(ended(instance)).isFalse();
    }

    @Test
    void unsignedReceiptCanReportOnlyTheStatusOfTheReferenceItKnows() {
        ProcessInstance payment = engine.getRuntimeService().startProcessInstanceByKey("await-payment");
        ProcessInstance sms = start("sms-roundtrip", "cfg", "vonage-unsigned", "to", TO, "text", "Hi");
        SmsCallbackHandler handler = handler();

        // anyone who reaches the endpoint may post an unsigned receipt, but a made-up reference matches nothing:
        // not another message of another instance ...
        String forged = payment.getId() + ":PaymentReceived:0000000000000000";
        assertThat(handler.handle(unsignedReceipt(forged)).status()).isEqualTo(409);
        assertThat(ended(payment)).isFalse();
        // ... and not the SMS of this instance without its nonce
        assertThat(handler.handle(unsignedReceipt(sms.getId() + ":SmsDeliveryStatus:0000000000000000"))
                        .status())
                .isEqualTo(409);
        assertThat(ended(sms)).isFalse();

        // the residual risk of allow-unsigned-callbacks: whoever knows the real reference reports its status
        assertThat(handler.handle(unsignedReceipt((String) historic(sms, "smsReference")))
                        .status())
                .isEqualTo(200);
        assertThat(ended(sms)).isTrue();
    }

    private static CallbackRequest unsignedReceipt(String reference) {
        return new CallbackRequest(
                "vonage-unsigned",
                "GET",
                Map.of(),
                "messageId=V-1&status=delivered&client-ref=" + Forms.encode(reference),
                "");
    }

    @Test
    void callbackFieldsAtTheDefaultLimitOf2000AreStringsAndOneMoreIsAJsonObjectValue() {
        assertThat(registry().stringVariableLimit()).isEqualTo(2000);
        assertFieldLimit(handler(), 2000);
    }

    @Test
    void raisedLimitOf4000KeepsFieldsOfThatLengthStringsAndConvertsLongerOnes() {
        Map<String, SmsProviderConfig> gatewayOnly = Map.of("gateway", TestProviders.gateway());
        SmsCallbackHandler raised =
                new SmsCallbackHandler(engine.getProcessEngine(), new SmsProviderRegistry(gatewayOnly, null, 4000));
        assertFieldLimit(raised, 4000);
    }

    /**
     * Message id and error code of exactly {@code limit} characters are String variables, of {@code limit + 1} JSON
     * object values that read back as the same String; either way the status is correlated.
     */
    private void assertFieldLimit(SmsCallbackHandler handler, int limit) {
        for (int length : List.of(limit, limit + 1)) {
            ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
            String reference = (String) historic(instance, "smsReference");
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("reference", reference);
            fields.put("messageId", "m".repeat(length));
            fields.put("status", "failed");
            fields.put("errorCode", "e".repeat(length));

            assertThat(handler.handle(gatewayCallback(fields)).status()).isEqualTo(200);

            assertThat(ended(instance)).isTrue();
            for (String variable : List.of(SmsCallbackHandler.MESSAGE_ID, SmsCallbackHandler.ERROR_CODE)) {
                String text = (variable.equals(SmsCallbackHandler.MESSAGE_ID) ? "m" : "e").repeat(length);
                TypedValue stored = historicTyped(instance, variable);
                assertThat(stored.getValue()).as(variable).isEqualTo(text);
                assertThat(stored.getType())
                        .as(variable + " of " + length)
                        .isEqualTo(length <= limit ? ValueType.STRING : ValueType.OBJECT);
            }
        }
    }

    /**
     * A status text that no provider vocabulary knows is refused whatever its length (it is never stored as a
     * variable, never correlated), at exactly the string-variable-limit and one character more, with the same answer.
     */
    @ParameterizedTest
    @ValueSource(ints = {2000, 2001})
    void anUnknownStatusAtTheLimitAndOneMoreIsRefusedWith422AndNothingIsStoredOrCorrelated(int length) {
        assertThat(registry().stringVariableLimit()).isEqualTo(2000);
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        String reference = (String) historic(instance, "smsReference");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("reference", reference);
        fields.put("messageId", "gw-1");
        fields.put("status", "x".repeat(length));

        SmsCallbackHandler.Response response = handler().handle(gatewayCallback(fields));

        assertThat(response.status()).isEqualTo(422);
        assertThat(response.body()).contains("unknown_status");
        assertThat(ended(instance)).isFalse();
        assertThat(waitsAt(instance, "awaitStatus")).isTrue();
        assertThat(engine.getRuntimeService()
                        .createVariableInstanceQuery()
                        .processInstanceIdIn(instance.getId())
                        .variableName(SmsCallbackHandler.PROVIDER_STATUS)
                        .count())
                .as("nothing of the refused status is stored")
                .isZero();
        // the sender's retry with a known status is still correlated
        assertThat(handler().handle(gatewayCallback(reference, "delivered")).status())
                .isEqualTo(200);
        assertThat(ended(instance)).isTrue();
    }

    @Test
    void immediateSendAnswerOverTheLimitDoesNotFailTheJobAfterTheProviderAcceptedTheMessage() {
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"" + "g".repeat(2001) + "\",\"status\":\"queued\"}")));

        // ERR-9: the connector cannot store the long id (its output mapping would fail at flush), and the job's retry
        // would send the SMS again, so the task completes with that one result null and a WARN
        ProcessInstance instance =
                start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi", "mode", "IMMEDIATE");

        assertThat(waitsAt(instance, "awaitStatus")).isTrue();
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
        assertThat(historic(instance, "smsReference")).isNotNull();
        assertThat(historic(instance, "sentProvider")).isEqualTo("http");
        assertThat(historic(instance, "sentMessageId")).isNull();
    }

    @Test
    void unknownAndCallbacklessConfigurationsGetTheSameAnswer() {
        SmsProviderConfig quiet = TestProviders.gateway();
        quiet.setCallbackUrl(null);
        quiet.setCallbackSecret(null);
        SmsCallbackHandler handler = new SmsCallbackHandler(
                engine.getProcessEngine(), new SmsProviderRegistry(Map.of("quiet", quiet), null));

        SmsCallbackHandler.Response known = handler.handle(new CallbackRequest("quiet", "POST", Map.of(), null, "{}"));
        SmsCallbackHandler.Response unknown =
                handler.handle(new CallbackRequest("missing", "POST", Map.of(), null, "{}"));

        assertThat(known.status()).isEqualTo(404);
        assertThat(known).isEqualTo(unknown);
    }

    @Test
    void logLinesCarryNoLineBreaksFromTheRequest() {
        Logger logger = (Logger) LoggerFactory.getLogger(SmsCallbackHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SmsCallbackHandler handler = handler();
            handler.handle(new CallbackRequest("evil\r\n2026-01-01 INFO forged entry", "POST", Map.of(), null, ""));
            ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
            handler.handle(gatewayCallback((String) historic(instance, "smsReference"), "lost\r\nforged entry"));

            assertThat(appender.list).hasSizeGreaterThanOrEqualTo(2);
            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain("\n").doesNotContain("\r");
            }
            assertThat(appender.list.get(0).getFormattedMessage()).contains("evil??2026-01-01");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void callbackServerDisconnectsAClientThatDoesNotSendItsBody() throws Exception {
        try (SmsCallbackHttpServer server = SmsCallbackHttpServer.builder(handler())
                .port(0)
                .threads(1)
                .requestTimeout(Duration.ofMillis(300))
                .build()) {
            server.start();
            try (Socket slow = new Socket("127.0.0.1", server.port())) {
                slow.setSoTimeout(10_000);
                OutputStream out = slow.getOutputStream();
                out.write(("POST /operaton-sms/callbacks/gateway HTTP/1.1\r\nHost: localhost\r\n"
                                + "Content-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"ref")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                InputStream in = slow.getInputStream();
                long started = System.nanoTime();
                int read;
                try {
                    read = in.read();
                } catch (SocketTimeoutException e) {
                    throw new AssertionError("the server kept the connection of a client that stalled its body", e);
                } catch (java.io.IOException reset) {
                    read = -1; // a reset is a closed connection as well
                }
                assertThat(read).as("connection closed without an answer").isEqualTo(-1);
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            }
            // the only worker thread is free again for the next callback
            HttpResponse<String> next = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create(
                                            "http://127.0.0.1:" + server.port() + "/operaton-sms/callbacks/missing"))
                                    .timeout(Duration.ofSeconds(5))
                                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(next.statusCode()).isEqualTo(404);
        }
    }

    @Test
    void vonageReferenceLimitIsCheckedInTheTransactionBeforeAnythingIsQueued() {
        DelegateExecution execution = (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getProcessInstanceId")) {
                        return "p".repeat(64);
                    }
                    throw new AssertionError("nothing else may be touched before validation: " + method.getName());
                });
        SmsMessage message = new SmsMessage("vonage", TO, null, "Hi", "A".repeat(30));

        assertThatThrownBy(() -> new SmsSender(registry()).send(message, DeliveryMode.JOB, execution))
                .isInstanceOf(SmsException.class)
                .hasMessageContaining("more than the 100 Vonage accepts");
        assertThat(sendJobs()).isEmpty();
        assertThat(WIREMOCK.findAll(anyRequestedFor(anyUrl()))).isEmpty();
    }
}
