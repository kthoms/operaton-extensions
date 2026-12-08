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

import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHttpServer;
import io.github.kthoms.operaton.connector.sms.internal.Forms;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.provider.TestSignatures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * Review additions: both delivery modes per provider, the incident paths, forged/stale/malformed callbacks,
 * unknown statuses, concurrent callbacks and the callback server's size cap, on the embedded engine.
 */
class SmsCallbackEngineTest extends AbstractSmsEngineTest {

    private static final String TO = "+4915112345678";
    private static final String TWILIO_MESSAGES =
            "/2010-04-01/Accounts/" + TestProviders.TWILIO_ACCOUNT_SID + "/Messages.json";

    @BeforeEach
    void deployModels() {
        deploy("sms-roundtrip", "sms-fire-and-forget");
    }

    private static void vonageAccepts() {
        WIREMOCK.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message-count\":\"1\",\"messages\":[{\"to\":\"4915112345678\","
                                + "\"message-id\":\"V-77\",\"status\":\"0\"}]}")));
    }

    private static void gatewayAccepts() {
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"gw-1\",\"status\":\"queued\"}")));
    }

    private static CallbackRequest vonageReceipt(String reference, String status, long timestamp, String secret) {
        Map<String, String> receipt = new TreeMap<>(Map.of(
                "msisdn",
                "4915112345678",
                "to",
                "AcmeClinic",
                "messageId",
                "V-77",
                "status",
                status,
                "client-ref",
                reference,
                "timestamp",
                Long.toString(timestamp)));
        receipt.put("sig", TestSignatures.vonage("sha256", secret, receipt));
        return new CallbackRequest(
                "vonage",
                "POST",
                Map.of("Content-Type", List.of("application/json")),
                null,
                Json.write(new LinkedHashMap<>(receipt)));
    }

    private static CallbackRequest gatewayCallback(String reference, String status, String secret, String errorCode) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("reference", reference);
        fields.put("messageId", "gw-1");
        fields.put("status", status);
        if (errorCode != null) {
            fields.put("errorCode", errorCode);
        }
        String body = Json.write(fields);
        return new CallbackRequest(
                "gateway",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/json"),
                        "X-Sms-Signature", List.of(TestSignatures.gateway(secret, body))),
                null,
                body);
    }

    private static CallbackRequest twilioCallback(
            String reference, String status, Map<String, String> extra, boolean tamper) {
        String statusCallback =
                TestProviders.callbackUrl("twilio") + (reference == null ? "" : "?ref=" + Forms.encode(reference));
        Map<String, String> fields = new LinkedHashMap<>(
                Map.of("MessageSid", "SM9", "MessageStatus", status, "AccountSid", TestProviders.TWILIO_ACCOUNT_SID));
        fields.putAll(extra);
        String body = Forms.encode(fields);
        String signature = TestSignatures.twilio(TestProviders.TWILIO_AUTH_TOKEN, statusCallback, body);
        if (tamper) {
            body = body.replace(status, "delivered");
        }
        return new CallbackRequest(
                "twilio",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/x-www-form-urlencoded"),
                        "X-Twilio-Signature", List.of(signature)),
                reference == null ? null : "ref=" + Forms.encode(reference),
                body);
    }

    private static String reference(ProcessInstance instance) {
        return (String) historic(instance, "smsReference");
    }

    @Test
    void vonageImmediateSendThenSignedReceiptCorrelates() {
        vonageAccepts();
        ProcessInstance instance = start("sms-roundtrip", "cfg", "vonage", "to", TO, "text", "Hi", "mode", "IMMEDIATE");
        assertThat(historic(instance, "sentMessageId")).isEqualTo("V-77");
        assertThat(handler()
                        .handle(vonageReceipt(
                                reference(instance),
                                "delivered",
                                Instant.now().getEpochSecond(),
                                TestProviders.VONAGE_SIGNATURE_SECRET))
                        .status())
                .isEqualTo(200);
        assertThat(ended(instance)).isTrue();
        assertThat(historic(instance, SmsCallbackHandler.DELIVERY_STATUS)).isEqualTo("DELIVERED");
        assertThat(historic(instance, SmsCallbackHandler.PROVIDER)).isEqualTo("vonage");
    }

    @Test
    void gatewayJobSendThenSignedCallbackCorrelates() {
        gatewayAccepts();
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        assertThat(historic(instance, "sentDeliveryMode")).isEqualTo("JOB");
        runSendJobs();
        assertThat(WIREMOCK.findAll(anyRequestedFor(urlEqualTo("/gateway/sms"))))
                .hasSize(1);
        SmsCallbackHandler handler = handler();
        assertThat(handler.handle(gatewayCallback(
                                reference(instance), "failed", TestProviders.GATEWAY_CALLBACK_SECRET, "E7"))
                        .status())
                .isEqualTo(200);
        assertThat(ended(instance)).isTrue();
        assertThat(historic(instance, SmsCallbackHandler.DELIVERY_STATUS)).isEqualTo("FAILED");
        assertThat(historic(instance, SmsCallbackHandler.ERROR_CODE)).isEqualTo("E7");
    }

    @Test
    void failedSendJobIncidentForVonageAndGateway() {
        WIREMOCK.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse().withStatus(503).withBody("down")));
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse().withStatus(500).withBody("boom")));
        for (String cfg : List.of("vonage", "gateway")) {
            ProcessInstance instance = start("sms-roundtrip", "cfg", cfg, "to", TO, "text", "Hi");
            String jobId = sendJobs().get(0).getId();
            for (int attempt = 0; attempt < 3; attempt++) {
                assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                        .as(cfg)
                        .isInstanceOf(SmsSendException.class);
            }
            List<Incident> incidents = engine.getRuntimeService()
                    .createIncidentQuery()
                    .processInstanceId(instance.getId())
                    .incidentType(Incident.FAILED_JOB_HANDLER_TYPE)
                    .list();
            assertThat(incidents).as(cfg).hasSize(1);
            assertThat(incidents.get(0).getIncidentMessage())
                    .as(cfg)
                    .contains("HTTP 5")
                    .doesNotContain(TO);
            assertThat(ended(instance)).as(cfg).isFalse();
            engine.getManagementService().deleteJob(jobId);
        }
    }

    /**
     * An instance that sends and ends in the same transaction still sends: the job is not bound to an execution,
     * so the end of the instance does not delete it.
     */
    @Test
    void instanceThatEndsInTheSendingTransactionStillSends() {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(201).withBody("{\"sid\":\"SM7\",\"status\":\"queued\"}")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("sms-fire-and-forget");

        assertThat(ended(instance)).isTrue();
        assertThat(runSendJobs()).isEqualTo(1);
        assertThat(WIREMOCK.findAll(anyRequestedFor(urlEqualTo(TWILIO_MESSAGES))))
                .hasSize(1);
        assertThat(sendJobs()).isEmpty();
    }

    /** A failed send of an ended instance is not lost: the job keeps it with a failedJob incident. */
    @Test
    void failedSendOfAnEndedInstanceKeepsTheJobWithAnIncident() {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(500).withBody("boom")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("sms-fire-and-forget");
        String jobId = sendJobs().get(0).getId();
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .isInstanceOf(SmsSendException.class);
        }

        assertThat(ended(instance)).isTrue();
        assertThat(sendJobs()).singleElement().satisfies(job -> {
            assertThat(job.getRetries()).isZero();
            // the instance had ended before the last retry: nothing to bind to, the job stays unbound
            assertThat(job.getProcessInstanceId()).isNull();
            assertThat(job.getExecutionId()).isNull();
        });
        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .incidentType(Incident.FAILED_JOB_HANDLER_TYPE)
                        .configuration(jobId)
                        .count())
                .isEqualTo(1);
        engine.getManagementService().deleteJob(jobId);
    }

    @Test
    void forgedTamperedStaleAndUnsignedCallbacksLeaveTheInstanceWaiting() {
        vonageAccepts();
        gatewayAccepts();
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(201).withBody("{\"sid\":\"SM9\",\"status\":\"queued\"}")));
        SmsCallbackHandler handler = handler();

        ProcessInstance twilio = start("sms-roundtrip", "to", TO, "text", "Hi");
        CallbackRequest tampered = twilioCallback(reference(twilio), "failed", Map.of(), true);
        assertThat(handler.handle(tampered).status()).isEqualTo(403);

        ProcessInstance vonage = start("sms-roundtrip", "cfg", "vonage", "to", TO, "text", "Hi");
        assertThat(handler.handle(vonageReceipt(
                                reference(vonage),
                                "delivered",
                                Instant.now().getEpochSecond() - 86_400,
                                TestProviders.VONAGE_SIGNATURE_SECRET))
                        .status())
                .isEqualTo(403);
        assertThat(handler.handle(vonageReceipt(
                                reference(vonage), "delivered", Instant.now().getEpochSecond(), "someone-elses-secret"))
                        .status())
                .isEqualTo(403);

        ProcessInstance gateway = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        assertThat(handler.handle(gatewayCallback(reference(gateway), "delivered", "wrong-secret", null))
                        .status())
                .isEqualTo(403);

        assertThat(ended(twilio)).isFalse();
        assertThat(ended(vonage)).isFalse();
        assertThat(ended(gateway)).isFalse();
    }

    @Test
    void intermediateStatusesOfEveryProviderAreAcknowledgedAndNotCorrelated() {
        vonageAccepts();
        gatewayAccepts();
        SmsCallbackHandler handler = handler();
        ProcessInstance vonage = start("sms-roundtrip", "cfg", "vonage", "to", TO, "text", "Hi");
        SmsCallbackHandler.Response accepted = handler.handle(vonageReceipt(
                reference(vonage), "accepted", Instant.now().getEpochSecond(), TestProviders.VONAGE_SIGNATURE_SECRET));
        assertThat(accepted.status()).isEqualTo(200);
        assertThat(accepted.body()).contains("ignored");
        ProcessInstance gateway = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        SmsCallbackHandler.Response queued = handler.handle(
                gatewayCallback(reference(gateway), "queued", TestProviders.GATEWAY_CALLBACK_SECRET, null));
        assertThat(queued.status()).isEqualTo(200);
        assertThat(queued.body()).contains("ignored");
        assertThat(ended(vonage)).isFalse();
        assertThat(ended(gateway)).isFalse();
    }

    @Test
    void unknownStatusIsRefusedWith422ForEveryProviderAndNothingCorrelates() {
        vonageAccepts();
        gatewayAccepts();
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(201).withBody("{\"sid\":\"SM9\",\"status\":\"queued\"}")));
        SmsCallbackHandler handler = handler();
        ProcessInstance twilio = start("sms-roundtrip", "to", TO, "text", "Hi");
        ProcessInstance vonage = start("sms-roundtrip", "cfg", "vonage", "to", TO, "text", "Hi");
        ProcessInstance gateway = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");

        assertThat(handler.handle(twilioCallback(reference(twilio), "teleported", Map.of(), false))
                        .status())
                .isEqualTo(422);
        assertThat(handler.handle(vonageReceipt(
                                reference(vonage),
                                "teleported",
                                Instant.now().getEpochSecond(),
                                TestProviders.VONAGE_SIGNATURE_SECRET))
                        .status())
                .isEqualTo(422);
        assertThat(handler.handle(gatewayCallback(
                                reference(gateway), "teleported", TestProviders.GATEWAY_CALLBACK_SECRET, null))
                        .status())
                .isEqualTo(422);
        assertThat(ended(twilio) || ended(vonage) || ended(gateway)).isFalse();
    }

    @Test
    void signedCallbacksWithMissingOrMalformedReferenceAreRefusedWith400() {
        SmsCallbackHandler handler = handler();
        assertThat(handler.handle(twilioCallback(null, "delivered", Map.of(), false))
                        .status())
                .isEqualTo(400);
        assertThat(handler.handle(twilioCallback("garbage", "delivered", Map.of(), false))
                        .status())
                .isEqualTo(400);
        // a well-formed reference to a process instance that does not exist is "not waiting", not a crash
        assertThat(handler.handle(twilioCallback(
                                "no-such-instance:SmsDeliveryStatus:0123456789abcdef", "delivered", Map.of(), false))
                        .status())
                .isEqualTo(409);
        // a process instance id with a line break is no reference (it would forge log lines)
        assertThat(handler.handle(
                                twilioCallback("a\nb:SmsDeliveryStatus:0123456789abcdef", "delivered", Map.of(), false))
                        .status())
                .isEqualTo(400);
    }

    @Test
    void callbackWithAnotherMessageNameThanTheInstanceWaitsForIsRefusedWith409() {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(201).withBody("{\"sid\":\"SM9\",\"status\":\"queued\"}")));
        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Hi");
        String forged = instance.getId() + ":OtherMessage:0123456789abcdef";

        assertThat(handler()
                        .handle(twilioCallback(forged, "delivered", Map.of(), false))
                        .status())
                .isEqualTo(409);
        assertThat(ended(instance)).isFalse();
    }

    @Test
    void concurrentFinalCallbacksForOneReferenceCorrelateExactlyOnce() throws Exception {
        gatewayAccepts();
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        SmsCallbackHandler handler = handler();
        int threads = 8;
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<SmsCallbackHandler.Response>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<SmsCallbackHandler.Response> call = () -> {
                    go.await();
                    return handler.handle(gatewayCallback(
                            reference(instance), "delivered", TestProviders.GATEWAY_CALLBACK_SECRET, null));
                };
                futures.add(pool.submit(call));
            }
            go.countDown();
            int correlated = 0;
            int duplicates = 0;
            for (Future<SmsCallbackHandler.Response> future : futures) {
                SmsCallbackHandler.Response response = future.get(30, TimeUnit.SECONDS);
                // the losers of the race are repeats of a correlated status: 200, never 409 or 500
                assertThat(response.status()).as(response.body()).isEqualTo(200);
                if (response.body().contains("\"correlated\"")) {
                    correlated++;
                } else if (response.body().contains("\"duplicate\"")) {
                    duplicates++;
                }
            }
            assertThat(correlated).isEqualTo(1);
            assertThat(duplicates).isEqualTo(threads - 1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(ended(instance)).isTrue();
        // the provider's retry of a loser is then acknowledged as a duplicate, never correlated twice
        SmsCallbackHandler.Response retry = handler.handle(
                gatewayCallback(reference(instance), "delivered", TestProviders.GATEWAY_CALLBACK_SECRET, null));
        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body()).contains("duplicate");
        // so is a repeat that reaches another node (a handler without memory) after the instance ended
        SmsCallbackHandler.Response otherNode = handler()
                .handle(gatewayCallback(reference(instance), "delivered", TestProviders.GATEWAY_CALLBACK_SECRET, null));
        assertThat(otherNode.status()).isEqualTo(200);
        assertThat(otherNode.body()).contains("duplicate");
    }

    @Test
    void callbackServerRefusesOversizedAndMisroutedRequests() throws Exception {
        try (SmsCallbackHttpServer server =
                SmsCallbackHttpServer.builder(handler()).port(0).build()) {
            server.start();
            String base = "http://127.0.0.1:" + server.port() + "/operaton-sms/callbacks/";
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> large = client.send(
                    HttpRequest.newBuilder(URI.create(base + "twilio"))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString("a=" + "x".repeat(64 * 1024 + 1)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(large.statusCode()).isEqualTo(413);

            HttpResponse<String> nested = client.send(
                    HttpRequest.newBuilder(URI.create(base + "twilio/extra"))
                            .POST(HttpRequest.BodyPublishers.ofString("a=b"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(nested.statusCode()).isEqualTo(404);

            HttpResponse<String> unsigned = client.send(
                    HttpRequest.newBuilder(URI.create(base + "twilio"))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString("MessageSid=SM1&MessageStatus=delivered"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(unsigned.statusCode()).isEqualTo(403);
        }
        assertThat(WIREMOCK.findAll(anyRequestedFor(anyUrl()))).isEmpty();
    }
}
