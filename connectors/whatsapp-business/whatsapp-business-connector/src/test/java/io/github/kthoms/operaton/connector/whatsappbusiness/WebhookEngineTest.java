/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappWebhookHandler;
import io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappWebhookHandler.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The inbound side on a real embedded engine: handshake, signed deliveries, correlation (rounds 1 to 3). */
class WebhookEngineTest extends AbstractWhatsappTest {

    private static final long NOW = 1_800_000_000L;

    private WhatsappWebhookHandler handler;

    private void start() {
        startEngine(config());
        deploy("wa-roundtrip.bpmn", "wa-two-replies.bpmn");
        handler = plugin.webhookHandler().orElseThrow();
    }

    private Response post(String body) {
        return handler.receive(sign(body), body.getBytes(StandardCharsets.UTF_8));
    }

    private ProcessInstance waitingProcess(String process, String contact, String messageId) {
        Map<String, Object> v = new HashMap<>();
        v.put("whatsappContact", contact);
        v.put("whatsappMessageId", messageId);
        return engine.getRuntimeService().startProcessInstanceByKey(process, v);
    }

    private ProcessInstance sentAppointment() {
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.SENT1", Fixtures.PHONE)));
        Map<String, Object> v = new HashMap<>();
        v.put("to", Fixtures.PHONE);
        v.put("template", "appointment_reminder");
        v.put("language", "en_US");
        v.put("bodyParameters", List.of("Ada"));
        v.put("quickReplyPayloads", List.of("confirm", "cancel"));
        v.put("text", null);
        v.put("bpmnErrorOn", null);
        return engine.getRuntimeService().startProcessInstanceByKey("wa-roundtrip", v);
    }

    private String activity(ProcessInstance instance) {
        return engine.getRuntimeService().getActiveActivityIds(instance.getId()).get(0);
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    // ---- round 1: happy path -------------------------------------------------------------------------------------

    @Test
    void quickReplyButtonThenStatusUpdatesRunTheProcessToItsEnd() {
        start();
        ProcessInstance instance = sentAppointment();
        assertThat(activity(instance)).isEqualTo("awaitReply");

        Response reply =
                post(Fixtures.buttonReply(Fixtures.PHONE, "wamid.IN1", "confirm", "Confirm", "wamid.SENT1", NOW));

        assertThat(reply).isEqualTo(new Response(200, "EVENT_RECEIVED"));
        assertThat(activity(instance)).isEqualTo("awaitStatus");
        assertThat(variable(instance, "whatsappReplyType")).isEqualTo("button");
        assertThat(variable(instance, "whatsappReplyPayload")).isEqualTo("confirm");
        assertThat(variable(instance, "whatsappReplyText")).isEqualTo("Confirm");
        assertThat(variable(instance, "whatsappReplyMessageId")).isEqualTo("wamid.IN1");
        assertThat(variable(instance, "whatsappReplyTo")).isEqualTo("wamid.SENT1");
        assertThat(variable(instance, "whatsappReplyTimestamp")).isEqualTo(NOW);

        assertThat(post(Fixtures.status("wamid.SENT1", "delivered", Fixtures.PHONE, NOW))
                        .status())
                .isEqualTo(200);
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("whatsappStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("delivered");
    }

    @Test
    void textAndInteractiveRepliesAreCorrelatedBySenderPhoneNumber() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");
        ProcessInstance bob = waitingProcess("wa-two-replies", "4917099999999", "m2");

        post(Fixtures.textReply(Fixtures.PHONE, "wamid.T1", "Yes, 10:00 works", NOW));
        assertThat(activity(ada)).isEqualTo("second");
        assertThat(activity(bob)).isEqualTo("first");
        assertThat(variable(ada, "whatsappReplyText")).isEqualTo("Yes, 10:00 works");
        assertThat(variable(ada, "whatsappReplyPayload")).isNull();

        post(Fixtures.interactiveReply(Fixtures.PHONE, "wamid.T2", "slot-2", "Tuesday", NOW));
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(ada.getId())
                        .count())
                .isZero();
        assertThat(activity(bob)).isEqualTo("first");
    }

    @Test
    void aMediaReplyIsCorrelatedByTypeOnlyAndNeverFetched() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");

        post(Fixtures.imageReply(Fixtures.PHONE, "wamid.IMG", NOW));

        assertThat(variable(ada, "whatsappReplyType")).isEqualTo("image");
        assertThat(variable(ada, "whatsappReplyText")).isNull();
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void failedStatusCarriesTheErrorAndAMessageForAnotherNumberIsIgnored() {
        start();
        ProcessInstance p = sentAppointment();
        post(Fixtures.textReply(Fixtures.PHONE, "wamid.T1", "ok", NOW));
        assertThat(activity(p)).isEqualTo("awaitStatus");

        assertThat(post(Fixtures.otherNumber(Fixtures.PHONE, "wamid.OTHER", NOW))
                        .status())
                .isEqualTo(200);
        assertThat(activity(p)).isEqualTo("awaitStatus");

        post(Fixtures.failedStatus("wamid.SENT1", Fixtures.PHONE, NOW));
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(p.getId())
                        .variableName("whatsappStatusErrorCode")
                        .singleResult()
                        .getValue())
                .isEqualTo("131026");
    }

    @Test
    void aReplyWhenNothingWaitsStartsNoProcessEvenWithAMessageStartEventOfTheSameName() {
        start();
        deploy("wa-start-on-reply.bpmn");

        Response response = post(Fixtures.textReply("4917011111111", "wamid.NOBODY", "hello?", NOW));

        assertThat(response.status()).isEqualTo(200);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("wa-start-on-reply")
                        .count())
                .isZero();
    }

    @Test
    void aDuplicateDeliveryOfTheSameEventIsDropped() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");
        String delivery = Fixtures.textReply(Fixtures.PHONE, "wamid.DUP", "once", NOW);

        post(delivery);
        post(delivery);

        assertThat(activity(ada)).isEqualTo("second");
        post(Fixtures.textReply(Fixtures.PHONE, "wamid.NEW", "twice", NOW));
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(ada.getId())
                        .count())
                .isZero();
    }

    @Test
    void textLongerThanTheStringVariableLimitIsStoredAsAJsonObjectValue() {
        WhatsappBusinessConfig config = config();
        config.setStringVariableLimit(10);
        startEngine(config);
        deploy("wa-two-replies.bpmn");
        handler = plugin.webhookHandler().orElseThrow();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");

        ProcessInstance bob = waitingProcess("wa-two-replies", "4917099999999", "m2");

        post(Fixtures.textReply(Fixtures.PHONE, "wamid.L1", "x".repeat(11), NOW));
        post(Fixtures.textReply("4917099999999", "wamid.L0", "y".repeat(10), NOW));

        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("whatsappReplyText")
                        .list())
                .extracting(
                        v -> v.getTypeName() + ":" + v.getProcessInstanceId().equals(ada.getId()))
                .containsExactlyInAnyOrder("object:true", "string:false");
        assertThat(bob.getId()).isNotEqualTo(ada.getId());
    }

    // ---- round 2: bad input ---------------------------------------------------------------------------------------

    @Test
    void handshakeEchoesTheChallengeOnlyForTheRightTokenAndMode() {
        start();
        assertThat(handler.verify("subscribe", VERIFY_TOKEN, "1158201444")).isEqualTo(new Response(200, "1158201444"));
        assertThat(handler.verify("subscribe", VERIFY_TOKEN + "x", "1158201444").status())
                .isEqualTo(403);
        assertThat(handler.verify("subscribe", VERIFY_TOKEN.substring(1), "1158201444")
                        .status())
                .isEqualTo(403);
        assertThat(handler.verify("subscribe", null, "1158201444").status()).isEqualTo(403);
        assertThat(handler.verify("unsubscribe", VERIFY_TOKEN, "1158201444").status())
                .isEqualTo(403);
        assertThat(handler.verify(null, VERIFY_TOKEN, "1158201444").status()).isEqualTo(403);
        assertThat(handler.verify("subscribe", VERIFY_TOKEN, null).status()).isEqualTo(400);
        assertThat(handler.verify("subscribe", VERIFY_TOKEN, "<script>alert(1)</script>")
                        .status())
                .isEqualTo(400);
        assertThat(handler.verify("subscribe", VERIFY_TOKEN, "a".repeat(257)).status())
                .isEqualTo(400);
        assertThat(handler.verify("subscribe", VERIFY_TOKEN, "a".repeat(256)).status())
                .isEqualTo(200);
    }

    @Test
    void aMissingWrongOrMalformedSignatureIsRefusedBeforeAnythingIsParsed() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");
        String body = Fixtures.textReply(Fixtures.PHONE, "wamid.X", "hi", NOW);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String good = sign(body);

        assertThat(handler.receive(null, bytes).status()).isEqualTo(401);
        assertThat(handler.receive("", bytes).status()).isEqualTo(401);
        assertThat(handler.receive(good.substring("sha256=".length()), bytes).status())
                .isEqualTo(401);
        assertThat(handler.receive("sha1=" + good.substring(7), bytes).status()).isEqualTo(401);
        assertThat(handler.receive(good.substring(0, good.length() - 1) + "0", bytes)
                        .status())
                .isEqualTo(401);
        assertThat(handler.receive(good + "00", bytes).status()).isEqualTo(401);
        // a signature of another body
        assertThat(handler.receive(sign(body + " "), bytes).status()).isEqualTo(401);
        // not even JSON, and unsigned: 401, never 400
        assertThat(handler.receive(null, "not json".getBytes(StandardCharsets.UTF_8))
                        .status())
                .isEqualTo(401);
        assertThat(activity(ada)).isEqualTo("first");
        // the right one
        assertThat(handler.receive(good.toUpperCase().replace("SHA256=", "sha256="), bytes)
                        .status())
                .isEqualTo(200);
        assertThat(activity(ada)).isEqualTo("second");
    }

    @Test
    void aBodyOneByteOverTheCapIsRefusedAndTheCapItselfPassesTheSizeCheck() {
        start();
        byte[] atCap = new byte[WhatsappWebhookHandler.MAX_BODY_BYTES];
        java.util.Arrays.fill(atCap, (byte) 'x');
        byte[] over = new byte[atCap.length + 1];
        java.util.Arrays.fill(over, (byte) 'x');

        assertThat(handler.receive(sign(over), over).status()).isEqualTo(413);
        // signed and at the cap: past the size check, then refused as no notification
        assertThat(handler.receive(sign(atCap), atCap).status()).isEqualTo(400);
    }

    @Test
    void signedButMalformedDeliveriesAreRefusedAndHandleNothing() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");
        String[] bodies = {
            "not json",
            "[]",
            "{\"object\":\"page\",\"entry\":[]}",
            "{\"object\":\"whatsapp_business_account\"}",
            "{\"object\":\"whatsapp_business_account\",\"entry\":{}}",
            "{\"object\":\"whatsapp_business_account\",\"entry\":[1]}",
            Fixtures.textReply(Fixtures.PHONE, "", "x", NOW),
            Fixtures.textReply(Fixtures.PHONE, "wamid.A", "x", NOW)
                    .replace("\"timestamp\":\"" + NOW + "\"", "\"timestamp\":\"soon\""),
            "[".repeat(66) + "]".repeat(66), // 65 levels below the root: over the reader's limit of 64
        };
        for (String body : bodies) {
            assertThat(post(body).status()).as(body).isEqualTo(400);
        }
        assertThat(activity(ada)).isEqualTo("first");
    }

    @Test
    void eventsOlderThanMaxEventAgeAreAcknowledgedAndIgnoredAtTheBoundary() {
        WhatsappBusinessConfig config = config();
        config.setMaxEventAge(Duration.ofMinutes(10));
        startEngine(config);
        deploy("wa-two-replies.bpmn");
        handler = plugin.webhookHandler().orElseThrow();
        long now = Instant.now().getEpochSecond();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");

        assertThat(post(Fixtures.textReply(Fixtures.PHONE, "wamid.OLD", "old", now - 605))
                        .status())
                .isEqualTo(200);
        assertThat(activity(ada)).isEqualTo("first");
        assertThat(post(Fixtures.textReply(Fixtures.PHONE, "wamid.EDGE", "edge", now - 590))
                        .status())
                .isEqualTo(200);
        assertThat(activity(ada)).isEqualTo("second");
    }

    // ---- round 3: failures ----------------------------------------------------------------------------------------

    @Test
    void aConcurrentUpdateOfTheProcessInstanceAnswers503SoThatMetaRetries() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");
        ProcessEngine real = engine;
        org.operaton.bpm.engine.RuntimeService failing =
                (org.operaton.bpm.engine.RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[] {org.operaton.bpm.engine.RuntimeService.class},
                        (proxy, method, args) -> {
                            if (method.getName().equals("createMessageCorrelation")) {
                                throw new org.operaton.bpm.engine.OptimisticLockingException("simulated conflict");
                            }
                            try {
                                return method.invoke(real.getRuntimeService(), args);
                            } catch (java.lang.reflect.InvocationTargetException e) {
                                throw e.getCause();
                            }
                        });
        ProcessEngine facade = (ProcessEngine) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ProcessEngine.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getRuntimeService")) {
                        return failing;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        WhatsappWebhookHandler conflicting = new WhatsappWebhookHandler(config(), facade);
        String body = Fixtures.textReply(Fixtures.PHONE, "wamid.C1", "hi", NOW);

        assertThat(conflicting.receive(sign(body), body.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(new Response(503, "temporarily unavailable, retry"));
        // the event was not remembered as handled: Meta's retry goes through
        assertThat(handler.receive(sign(body), body.getBytes(StandardCharsets.UTF_8))
                        .status())
                .isEqualTo(200);
        assertThat(activity(ada)).isEqualTo("second");
    }

    @Test
    void aWebhookOnAnEngineWithoutAJsonSerializerRefusesToStartInsteadOfDroppingTheFirstLongReply() {
        // no Spin plugin in this engine: a reply longer than the limit could not be stored
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("whatsapp-nospin-" + java.util.UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        engine = configuration.buildProcessEngine();

        assertThatThrownBy(() -> new WhatsappWebhookHandler(config(), engine))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("The WhatsApp Business webhook")
                .hasMessageContaining("application/json")
                .hasMessageContaining("operaton-spin-dataformat-json-jackson");
        engine.close();
        engine = null;

        // the same through the plugin: the engine does not start
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl withPlugin =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        withPlugin.setProcessEngineName("whatsapp-nospin-plugin-" + java.util.UUID.randomUUID());
        withPlugin.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        withPlugin.setJobExecutorActivate(false);
        WhatsappBusinessPlugin webhookPlugin = new WhatsappBusinessPlugin();
        webhookPlugin.setConfig(config());
        withPlugin.getProcessEnginePlugins().add(webhookPlugin);
        assertThatThrownBy(withPlugin::buildProcessEngine)
                .hasStackTraceContaining("application/json")
                .hasStackTraceContaining("operaton-engine-plugin-spin");

        // without the webhook (no app secret, no verify token) the engine needs no JSON serializer
        WhatsappBusinessConfig outbound = config();
        outbound.setAppSecret(null);
        outbound.setWebhookVerifyToken(null);
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl outboundOnly =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        outboundOnly.setProcessEngineName("whatsapp-nospin-outbound-" + java.util.UUID.randomUUID());
        outboundOnly.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        outboundOnly.setJobExecutorActivate(false);
        WhatsappBusinessPlugin outboundPlugin = new WhatsappBusinessPlugin();
        outboundPlugin.setConfig(outbound);
        outboundOnly.getProcessEnginePlugins().add(outboundPlugin);
        engine = outboundOnly.buildProcessEngine();
        assertThat(outboundPlugin.webhookHandler()).isEmpty();
    }

    @Test
    void aReplyWithoutThePhoneNumberIdIsIgnoredWithAWarningWhateverElseItCarries() {
        start();
        ProcessInstance ada = waitingProcess("wa-two-replies", Fixtures.PHONE, "m1");
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                "io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappEvent");
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String noMetadata = Fixtures.withoutMetadata(Fixtures.textReply(Fixtures.PHONE, "wamid.NM", "hi", NOW));
            String noNumber = Fixtures.withoutPhoneNumberId(Fixtures.textReply(Fixtures.PHONE, "wamid.NN", "hi", NOW));

            assertThat(post(noMetadata).status()).isEqualTo(200);
            assertThat(post(noNumber).status()).isEqualTo(200);

            assertThat(activity(ada)).isEqualTo("first");
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .hasSize(2)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage())
                            .contains("without metadata.phone_number_id is ignored"));
        } finally {
            logger.detachAppender(appender);
        }
        // the same event with the right number is handled
        assertThat(post(Fixtures.textReply(Fixtures.PHONE, "wamid.OK", "hi", NOW))
                        .status())
                .isEqualTo(200);
        assertThat(activity(ada)).isEqualTo("second");
    }

    @Test
    void twoConcurrentDeliveriesOfOneEventCorrelateOnce() throws Exception {
        start();
        deploy("wa-blocking-reply.bpmn");
        ProcessInstance ada = waitingProcess("wa-blocking-reply", Fixtures.PHONE, "m1");
        BlockingListener.reset();
        String delivery = Fixtures.textReply(Fixtures.PHONE, "wamid.RACE", "once", NOW);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Response> first = pool.submit(() -> post(delivery));
            // the first delivery is inside the engine now, its correlation is held open
            assertThat(BlockingListener.entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    .isTrue();

            java.util.concurrent.Future<Response> duplicate = pool.submit(() -> post(delivery));
            // the duplicate is answered while the first is still in flight; it must not correlate
            assertThat(duplicate.get(10, java.util.concurrent.TimeUnit.SECONDS))
                    .isEqualTo(new Response(200, "EVENT_RECEIVED"));
            assertThat(BlockingListener.CALLS.get()).isEqualTo(1);

            BlockingListener.release.countDown();
            assertThat(first.get(10, java.util.concurrent.TimeUnit.SECONDS))
                    .isEqualTo(new Response(200, "EVENT_RECEIVED"));
        } finally {
            BlockingListener.release.countDown();
            pool.shutdownNow();
        }
        assertThat(BlockingListener.CALLS.get()).isEqualTo(1);
        assertThat(activity(ada)).isEqualTo("after");
    }

    @Test
    void theWebhookNeedsBothSecrets() {
        WhatsappBusinessConfig noSecret = config();
        noSecret.setAppSecret(null);
        assertThatThrownBy(() -> startEngine(noSecret))
                .hasStackTraceContaining("setting 'app-secret' is required when webhook-verify-token is set");
        WhatsappBusinessConfig noToken = config();
        noToken.setWebhookVerifyToken(" ");
        assertThatThrownBy(() -> startEngine(noToken))
                .hasStackTraceContaining("setting 'webhook-verify-token' is required when app-secret is set");

        WhatsappBusinessConfig outbound = config();
        outbound.setAppSecret(null);
        outbound.setWebhookVerifyToken(null);
        startEngine(outbound);
        assertThat(plugin.webhookHandler()).isEmpty();
        assertThatThrownBy(() -> new WhatsappWebhookHandler(outbound, engine))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("app-secret and webhook-verify-token");
    }
}
