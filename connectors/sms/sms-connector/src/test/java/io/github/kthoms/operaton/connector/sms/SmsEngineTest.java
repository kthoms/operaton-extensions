/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connector, the delegate and the callback handler against an embedded engine and WireMock providers. */
class SmsEngineTest extends AbstractSmsEngineTest {

    private static final String TO = "+4915112345678";
    private static final String TWILIO_MESSAGES =
            "/2010-04-01/Accounts/" + TestProviders.TWILIO_ACCOUNT_SID + "/Messages.json";

    @BeforeEach
    void deployModels() {
        deploy("sms-roundtrip", "sms-rollback", "sms-delegate");
    }

    private static void twilioAccepts(String sid) {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"" + sid + "\",\"status\":\"queued\"}")));
    }

    private static Map<String, String> sentForm(LoggedRequest request) {
        return Forms.first(Forms.decode(request.getBodyAsString()));
    }

    private static LoggedRequest onlyRequest() {
        List<LoggedRequest> requests = WIREMOCK.findAll(anyRequestedFor(anyUrl()));
        assertThat(requests).hasSize(1);
        return requests.get(0);
    }

    /** A Twilio status callback for the message whose StatusCallback URL Twilio received, signed as Twilio does. */
    private static CallbackRequest twilioCallback(String statusCallback, String sid, String status) {
        URI uri = URI.create(statusCallback);
        String body = Forms.encode(new LinkedHashMap<>(Map.of(
                "MessageSid", sid,
                "SmsSid", sid,
                "MessageStatus", status,
                "AccountSid", TestProviders.TWILIO_ACCOUNT_SID,
                "To", TO)));
        String signature = TestSignatures.twilio(TestProviders.TWILIO_AUTH_TOKEN, statusCallback, body);
        return new CallbackRequest(
                "twilio",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/x-www-form-urlencoded"),
                        "X-Twilio-Signature", List.of(signature)),
                uri.getRawQuery(),
                body);
    }

    @Test
    void twilioMessageIsSentByAJobAndItsDeliveryStatusCorrelated() {
        twilioAccepts("SM0001");

        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Your appointment is tomorrow");

        assertThat(historic(instance, "sentDeliveryMode")).isEqualTo("JOB");
        assertThat(historic(instance, "sentMessageId")).isNull();
        // committed, nothing sent yet: the job is the durable record of the message (a crash here loses nothing)
        assertThat(WIREMOCK.findAll(anyRequestedFor(anyUrl()))).isEmpty();
        List<JobEntity> jobs = sendJobs();
        assertThat(jobs).hasSize(1);
        JobEntity job = jobs.get(0);
        // not the instance's job until its last retry: migration and the instance's end leave it alone
        assertThat(job.getProcessInstanceId()).isNull();
        assertThat(job.getExecutionId()).isNull();
        assertThat(job.getProcessDefinitionId()).isEqualTo(instance.getProcessDefinitionId());
        assertThat(job.getDeploymentId())
                .isEqualTo(engine.getRepositoryService()
                        .getProcessDefinition(instance.getProcessDefinitionId())
                        .getDeploymentId());
        assertThat(job.getPriority()).as("jobPriority of operaton.cfg.xml").isEqualTo(7);
        assertThat(job.isExclusive()).isFalse();
        assertThat(job.getRetries()).isEqualTo(3);
        String payloadId = job.getJobHandlerConfigurationRaw();
        assertThat(storedMessage(payloadId))
                .contains(TO, "Your appointment is tomorrow", "\"config\":\"twilio\"")
                .doesNotContain(TestProviders.TWILIO_AUTH_TOKEN)
                .doesNotContain(TestProviders.TWILIO_ACCOUNT_SID);
        String reference = (String) historic(instance, "smsReference");
        assertThat(variable(instance, "smsAwaitedReference_SmsDeliveryStatus")).isEqualTo(reference);

        assertThat(runSendJobs()).isEqualTo(1);
        assertThat(sendJobs()).isEmpty();
        assertThat(storedMessage(payloadId))
                .as("the stored message is deleted with its job")
                .isNull();
        LoggedRequest request = onlyRequest();
        assertThat(request.getHeader("Authorization"))
                .isEqualTo("Basic "
                        + Base64.getEncoder()
                                .encodeToString(
                                        (TestProviders.TWILIO_ACCOUNT_SID + ":" + TestProviders.TWILIO_AUTH_TOKEN)
                                                .getBytes(StandardCharsets.UTF_8)));
        Map<String, String> form = sentForm(request);
        assertThat(form)
                .containsEntry("To", TO)
                .containsEntry("From", "+15005550006")
                .containsEntry("Body", "Your appointment is tomorrow");
        assertThat(reference).startsWith(instance.getId() + ":SmsDeliveryStatus:");
        assertThat(form.get("StatusCallback"))
                .isEqualTo(TestProviders.callbackUrl("twilio") + "?ref=" + Forms.encode(reference));

        SmsCallbackHandler handler = handler();
        SmsCallbackHandler.Response sent = handler.handle(twilioCallback(form.get("StatusCallback"), "SM0001", "sent"));
        assertThat(sent.status()).isEqualTo(200);
        assertThat(sent.body()).contains("ignored");
        assertThat(ended(instance)).isFalse();

        SmsCallbackHandler.Response delivered =
                handler.handle(twilioCallback(form.get("StatusCallback"), "SM0001", "delivered"));
        assertThat(delivered.status()).isEqualTo(200);
        assertThat(delivered.body()).contains("correlated");
        assertThat(ended(instance)).isTrue();
        assertThat(historic(instance, SmsCallbackHandler.DELIVERY_STATUS)).isEqualTo("DELIVERED");
        assertThat(historic(instance, SmsCallbackHandler.PROVIDER_STATUS)).isEqualTo("delivered");
        assertThat(historic(instance, SmsCallbackHandler.MESSAGE_ID)).isEqualTo("SM0001");
        assertThat(historic(instance, SmsCallbackHandler.PROVIDER)).isEqualTo("twilio");
        assertThat(historic(instance, SmsCallbackHandler.ERROR_CODE)).isNull();
        assertThat(historic(instance, "smsAwaitedReference_SmsDeliveryStatus"))
                .as("answered once: a replay matches nothing")
                .isNull();

        SmsCallbackHandler.Response again =
                handler.handle(twilioCallback(form.get("StatusCallback"), "SM0001", "read"));
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body()).contains("duplicate");
    }

    @Test
    void nothingIsSentWhenTheTransactionRollsBack() {
        twilioAccepts("SM0002");

        assertThatThrownBy(() -> start("sms-rollback")).hasMessageContaining("failing after the send task");

        assertThat(sendJobs()).as("the job rolled back with the transaction").isEmpty();
        assertThat(runSendJobs()).isZero();
        assertThat(WIREMOCK.findAll(anyRequestedFor(anyUrl()))).isEmpty();
    }

    @Test
    void failedSendIsRetriedWithTheCycleAndEndsInAFailedJobIncidentOnTheInstance() {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":21211,\"message\":\"The 'To' number " + TO
                                + " is not a valid phone number.\",\"status\":400}")));

        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Hello");
        String jobId = sendJobs().get(0).getId();

        // R3/PT1M: three attempts, each failure moves the job a minute ahead
        for (int attempt = 1; attempt <= 3; attempt++) {
            long before = System.currentTimeMillis();
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasMessageContaining("Twilio error 21211");
            Job failed =
                    engine.getManagementService().createJobQuery().jobId(jobId).singleResult();
            assertThat(failed.getRetries())
                    .as("retries after attempt " + attempt)
                    .isEqualTo(3 - attempt);
            if (attempt < 3) {
                assertThat(failed.getDuedate().getTime())
                        .as("next attempt a minute later")
                        .isBetween(before + 55_000, System.currentTimeMillis() + 65_000);
            }
        }
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo(TWILIO_MESSAGES))))
                .hasSize(3);

        List<Incident> incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .incidentType(Incident.FAILED_JOB_HANDLER_TYPE)
                .list();
        assertThat(incidents).hasSize(1);
        Incident incident = incidents.get(0);
        assertThat(incident.getActivityId()).isEqualTo("awaitStatus");
        assertThat(incident.getConfiguration()).isEqualTo(jobId);
        assertThat(incident.getIncidentMessage())
                .contains("HTTP 400", "Twilio error 21211", "+49*********78")
                .doesNotContain(TO)
                .doesNotContain(TestProviders.TWILIO_AUTH_TOKEN);
        assertThat(ended(instance)).isFalse();

        // an operator retries after the cause is fixed: the job sends, resolves the incident and is deleted
        twilioAccepts("SM0010");
        engine.getManagementService().setJobRetries(jobId, 1);
        engine.getManagementService().executeJob(jobId);
        assertThat(sendJobs()).isEmpty();
        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void failedImmediateSendFailsTheServiceTask() {
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse().withStatus(503).withBody("upstream down")));

        assertThatThrownBy(() -> start("sms-roundtrip", "to", TO, "text", "Hello", "mode", "IMMEDIATE"))
                .isInstanceOf(SmsSendException.class)
                .hasMessageContaining("HTTP 503")
                .hasMessageContaining("upstream down");

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("sms-roundtrip")
                        .count())
                .isZero();
    }

    @Test
    void immediateSendReturnsTheMessageId() {
        twilioAccepts("SM0003");

        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Hello", "mode", "IMMEDIATE");

        assertThat(historic(instance, "sentMessageId")).isEqualTo("SM0003");
        assertThat(historic(instance, "sentDeliveryMode")).isEqualTo("IMMEDIATE");
        assertThat(historic(instance, "sentProvider")).isEqualTo("twilio");
    }

    @Test
    void invalidNumberFailsTheTransactionBeforeAnythingIsSent() {
        twilioAccepts("SM0004");

        assertThatThrownBy(() -> start("sms-roundtrip", "to", "015112345678", "text", "Hello"))
                .isInstanceOf(SmsException.class)
                .hasMessageContaining("not an E.164 number")
                .hasMessageNotContaining("015112345678");

        assertThat(WIREMOCK.findAll(anyRequestedFor(anyUrl()))).isEmpty();
    }

    @Test
    void unknownParameterOrDeliveryModeFails() {
        assertThatThrownBy(() -> start("sms-roundtrip", "to", TO, "text", "Hello", "mode", "LATER"))
                .isInstanceOf(SmsException.class)
                .hasMessageContaining("JOB or IMMEDIATE");
        assertThatThrownBy(() -> start("sms-roundtrip", "to", TO, "text", "Hello", "cfg", "nexmo"))
                .isInstanceOf(SmsException.class)
                .hasMessageContaining("Unknown SMS provider configuration 'nexmo'");
    }

    @Test
    void vonageMessageAndSignedDeliveryReceipt() {
        WIREMOCK.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message-count\":\"1\",\"messages\":[{\"to\":\"4915112345678\","
                                + "\"message-id\":\"V-0001\",\"status\":\"0\"}]}")));

        ProcessInstance instance = start("sms-roundtrip", "cfg", "vonage", "to", TO, "text", "Ärztin: Termin 9 Uhr");
        runSendJobs();

        Map<String, String> form = sentForm(onlyRequest());
        String reference = (String) historic(instance, "smsReference");
        assertThat(form)
                .containsEntry("to", "4915112345678")
                .containsEntry("from", "AcmeClinic")
                .containsEntry("client-ref", reference)
                .containsEntry("callback", TestProviders.callbackUrl("vonage").toString())
                .doesNotContainKey("type");

        Map<String, String> receipt = new TreeMap<>(Map.of(
                "msisdn", "4915112345678",
                "to", "AcmeClinic",
                "messageId", "V-0001",
                "status", "failed",
                "err-code", "6",
                "client-ref", reference,
                "timestamp", Long.toString(Instant.now().getEpochSecond())));
        Map<String, String> forged = new TreeMap<>(receipt);
        forged.put("sig", TestSignatures.vonage("sha256", "wrong-secret", receipt));
        SmsCallbackHandler handler = handler();
        SmsCallbackHandler.Response rejected = handler.handle(jsonCallback("vonage", forged, Map.of()));
        assertThat(rejected.status()).isEqualTo(403);
        assertThat(ended(instance)).isFalse();

        receipt.put("sig", TestSignatures.vonage("sha256", TestProviders.VONAGE_SIGNATURE_SECRET, receipt));
        SmsCallbackHandler.Response accepted = handler.handle(jsonCallback("vonage", receipt, Map.of()));
        assertThat(accepted.status()).isEqualTo(200);
        assertThat(ended(instance)).isTrue();
        assertThat(historic(instance, SmsCallbackHandler.DELIVERY_STATUS)).isEqualTo("FAILED");
        assertThat(historic(instance, SmsCallbackHandler.ERROR_CODE)).isEqualTo("6");
        assertThat(historic(instance, SmsCallbackHandler.MESSAGE_ID)).isEqualTo("V-0001");
    }

    @Test
    void delegateSendsThroughTheGatewayAndItsOwnStatusMessageIsCorrelated() {
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"gw-17\",\"status\":\"queued\"}")));

        ProcessInstance instance = start("sms-delegate", "to", TO);

        assertThat(historic(instance, "reminderMessageId")).isEqualTo("gw-17");
        assertThat(historic(instance, "reminderProviderStatus")).isEqualTo("queued");
        assertThat(historic(instance, "reminderConfig")).isEqualTo("gateway");
        String reference = (String) historic(instance, "reminderReference");
        assertThat(reference).startsWith(instance.getId() + ":ReminderStatus:");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/gateway/sms"))
                .withHeader("Authorization", equalTo(TestProviders.GATEWAY_AUTHORIZATION)));
        Map<String, Object> sent = Json.readObject(onlyRequest().getBodyAsString());
        assertThat(sent)
                .containsEntry("to", TO)
                .containsEntry("from", "+4930123456")
                .containsEntry("reference", reference)
                .containsEntry(
                        "callbackUrl", TestProviders.callbackUrl("gateway").toString());

        String body = Json.write(
                new LinkedHashMap<>(Map.of("reference", reference, "messageId", "gw-17", "status", "delivered")));
        SmsCallbackHandler.Response response = handler()
                .handle(new CallbackRequest(
                        "gateway",
                        "POST",
                        Map.of(
                                "Content-Type", List.of("application/json"),
                                "X-Sms-Signature",
                                        List.of(TestSignatures.gateway(TestProviders.GATEWAY_CALLBACK_SECRET, body))),
                        null,
                        body));

        assertThat(response.status()).isEqualTo(200);
        assertThat(ended(instance)).isTrue();
        assertThat(historic(instance, SmsCallbackHandler.DELIVERY_STATUS)).isEqualTo("DELIVERED");
    }

    @Test
    void callbackForAnInstanceThatDoesNotWaitIsRefusedWith409() {
        twilioAccepts("SM0005");
        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Hello", "mode", "IMMEDIATE");
        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "test");
        String statusCallback = sentForm(onlyRequest()).get("StatusCallback");

        SmsCallbackHandler.Response response = handler().handle(twilioCallback(statusCallback, "SM0005", "delivered"));

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.body()).contains("not_waiting");
    }

    @Test
    void callbackForUnknownConfigurationOrWithBadInputIsRefused() {
        SmsCallbackHandler handler = handler();
        assertThat(handler.handle(new CallbackRequest("nope", "POST", Map.of(), null, ""))
                        .status())
                .isEqualTo(404);
        assertThat(handler.handle(new CallbackRequest(
                                "twilio",
                                "POST",
                                Map.of("Content-Type", List.of("application/x-www-form-urlencoded")),
                                "ref=x",
                                "MessageSid=SM1&MessageStatus=delivered"))
                        .status())
                .isEqualTo(403);
        assertThat(handler.handle(new CallbackRequest("twilio", "GET", Map.of(), null, ""))
                        .status())
                .isEqualTo(405);
    }

    @Test
    void callbackServerCorrelatesOverHttp() throws Exception {
        twilioAccepts("SM0006");
        ProcessInstance instance = start("sms-roundtrip", "to", TO, "text", "Hello");
        runSendJobs();
        String statusCallback = sentForm(onlyRequest()).get("StatusCallback");
        CallbackRequest callback = twilioCallback(statusCallback, "SM0006", "undelivered");

        try (SmsCallbackHttpServer server =
                SmsCallbackHttpServer.builder(handler()).port(0).build()) {
            server.start();
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port()
                                            + "/operaton-sms/callbacks/twilio?" + callback.rawQuery()))
                                    .header("Content-Type", "application/x-www-form-urlencoded")
                                    .header("X-Twilio-Signature", callback.header("X-Twilio-Signature"))
                                    .POST(HttpRequest.BodyPublishers.ofString(callback.body()))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
        }
        assertThat(ended(instance)).isTrue();
        assertThat(historic(instance, SmsCallbackHandler.DELIVERY_STATUS)).isEqualTo("FAILED");
    }

    private static CallbackRequest jsonCallback(
            String config, Map<String, String> fields, Map<String, String> headers) {
        Map<String, List<String>> all = new LinkedHashMap<>();
        all.put("Content-Type", List.of("application/json"));
        headers.forEach((name, value) -> all.put(name, List.of(value)));
        return new CallbackRequest(config, "POST", all, null, Json.write(fields));
    }
}
