/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static io.github.kthoms.operaton.connector.telegram.InboundSupport.callback;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.logged;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.message;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.TelegramWebhookHandler;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.DeploymentBuilder;

/** Webhook mode: the secret token check, the answers Telegram reacts to, and the registration with {@code setWebhook}. */
class InboundWebhookTest {

    private static final String SECRET = "s3cret_token-1";
    private static final String URL = "https://bots.example/telegram/webhook/hook";

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;
    private ListAppender<ILoggingEvent> logs;
    private TelegramWebhookHandler handler;

    @BeforeEach
    void capture() {
        logs = InboundSupport.capture();
        api = new FakeBotApi();
        FlakyDelegate.FAILURES.set(0);
        FlakyDelegate.EXECUTIONS.set(0);
    }

    @AfterEach
    void shutDown() {
        plugin.close();
        engine.close();
        api.close();
        InboundSupport.release(logs);
    }

    private void start(String webhookUrl) {
        TelegramBotConfig bot = Engines.bot(api, "222:hook-token");
        bot.setInboundMode(InboundMode.WEBHOOK);
        bot.setWebhookSecretToken(SECRET);
        bot.setWebhookUrl(webhookUrl);
        plugin = Engines.plugin(Map.of("hook", bot), InboundSupport.routes());
        engine = Engines.build(plugin);
        DeploymentBuilder deployment = engine.getRepositoryService().createDeployment();
        for (String resource : InboundSupport.DEPLOYED.split(" ")) {
            deployment.addClasspathResource(resource);
        }
        deployment.deploy();
        handler = plugin.webhookHandler("hook").orElseThrow();
    }

    private TelegramWebhookHandler.Response post(String secret, String body) {
        return handler.handle(secret, body.getBytes(StandardCharsets.UTF_8));
    }

    private long count(String processKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(processKey)
                .count();
    }

    @Test
    void startRegistersTheWebhookWithTheSecretAndTheUpdateTypesTheRoutesNeed() {
        start(URL);

        assertThat(api.calls("setWebhook")).hasSize(1);
        assertThat(api.calls("setWebhook").get(0).text())
                .isEqualTo("{\"url\":\"" + URL + "\",\"secret_token\":\"" + SECRET
                        + "\",\"allowed_updates\":[\"message\",\"callback_query\"]}");
        assertThat(api.calls("getUpdates")).isEmpty();
        assertThat(api.calls("deleteWebhook")).isEmpty();
    }

    @Test
    void withoutAWebhookUrlNothingIsRegisteredAndTheOperatorDoesIt() {
        start(null);

        assertThat(api.calls()).isEmpty();
        assertThat(plugin.webhookHandler("hook")).isPresent();
    }

    @Test
    void aFailingRegistrationStopsTheStart() {
        api.script("setWebhook", 400, "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: bad webhook\"}");

        TelegramBotConfig bot = Engines.bot(api, "222:hook-token");
        bot.setInboundMode(InboundMode.WEBHOOK);
        bot.setWebhookSecretToken(SECRET);
        bot.setWebhookUrl(URL);
        plugin = Engines.plugin(Map.of("hook", bot), InboundSupport.routes());

        assertThatThrownBy(() -> {
                    engine = Engines.build(plugin);
                })
                .hasMessageContaining("setWebhook failed with HTTP 400: Bad Request: bad webhook");
        // the registration failed during engine start: nothing is left running
        engine = Engines.build(Engines.plugin(Map.of("x", Engines.bot(api, "1:x")), List.of()));
        assertThat(plugin.webhookHandler("hook")).isEmpty();
    }

    @Test
    void aDeliveryWithAMissingOrWrongSecretIsRefusedAndHandlesNothing() {
        start(null);
        String update = message(1, 42, 7, "alice", "/ticket x");

        assertThat(post(null, update)).isEqualTo(new TelegramWebhookHandler.Response(401, "invalid secret token"));
        assertThat(post("wrong", update).status()).isEqualTo(401);
        assertThat(post(SECRET + "x", update).status()).isEqualTo(401);

        assertThat(count("support-ticket")).isZero();
        assertThat(logs.list.stream()
                        .filter(e -> e.getLevel() == Level.WARN)
                        .filter(e -> e.getFormattedMessage().contains("missing or wrong secret token"))
                        .count())
                .isEqualTo(3);
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains(SECRET));
    }

    @Test
    void aValidDeliveryStartsTheProcessAndARedeliveryIsAcknowledgedButDropped() {
        start(null);
        String update = message(11, 42, 7, "alice", "/ticket webhook ticket");

        assertThat(post(SECRET, update)).isEqualTo(new TelegramWebhookHandler.Response(200, "STARTED"));
        assertThat(post(SECRET, update)).isEqualTo(new TelegramWebhookHandler.Response(200, "DUPLICATE"));

        assertThat(count("support-ticket")).isEqualTo(1);
    }

    @Test
    void withoutAJsonSerializerALongTextIsAnsweredWith500SoTelegramResendsAndNothingStarts() {
        start(null);

        assertThat(post(SECRET, message(3001, 555, 31, null, "feedback: " + "x".repeat(2500))))
                .isEqualTo(new TelegramWebhookHandler.Response(500, "update failed"));

        assertThat(count("feedback")).isZero();
        assertThat(logs.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR
                        && e.getFormattedMessage().contains("webhook update failed")
                        && e.getThrowableProxy() != null
                        && e.getThrowableProxy().getMessage().contains("the engine has no serializer"));
    }

    @Test
    void aButtonPressByWebhookCorrelatesAndIsAnswered() {
        start(null);
        engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "4711"));

        assertThat(post(SECRET, callback(21, "cb-w", 8, "bob", "reject:4711")).message())
                .isEqualTo("CORRELATED");

        assertThat(count("order-approval")).isZero();
        assertThat(api.calls("answerCallbackQuery").get(0).text())
                .isEqualTo("{\"callback_query_id\":\"cb-w\",\"text\":\"Recorded\"}");
    }

    @Test
    void aBodyThatIsNotAnUpdateIsABadRequestAndATooLargeBodyIsRefused() {
        start(null);

        assertThat(post(SECRET, "not json").status()).isEqualTo(400);
        assertThat(post(SECRET, "[1,2]").status()).isEqualTo(400);
        assertThat(post(SECRET, "{\"message\":{}}").status()).isEqualTo(200); // no update_id: rejected for good
        assertThat(handler.handle(SECRET, new byte[TelegramWebhookHandler.MAX_BODY_BYTES + 1])
                        .status())
                .isEqualTo(413);
    }

    @Test
    void anUpdateThatCanNeverBeHandledIsAcknowledgedSoTelegramStopsResendingIt() {
        start(null);

        assertThat(post(SECRET, message(31, 42, 7, null, "/ticket no username")))
                .isEqualTo(new TelegramWebhookHandler.Response(200, "REJECTED"));

        assertThat(count("support-ticket")).isZero();
        assertThat(
                        logged(
                                logs,
                                Level.ERROR,
                                "webhook update cannot be handled and is dropped: Route 'ticket' maps 'username', but update 31 does not carry it"))
                .isTrue();
    }

    @Test
    void aTemporaryFailureAnswers503AndTheRetryIsHandled() {
        FlakyDelegate.FAILURES.set(1);
        start(null);
        String update = message(41, 42, 7, "alice", "/flaky");

        assertThat(post(SECRET, update))
                .isEqualTo(new TelegramWebhookHandler.Response(503, "temporarily unavailable, retry"));
        assertThat(count("flaky-start")).isZero();
        assertThat(post(SECRET, update)).isEqualTo(new TelegramWebhookHandler.Response(200, "STARTED"));

        assertThat(count("flaky-start")).isEqualTo(1);
    }

    @Test
    void anUnexpectedFailureAnswers500SoTelegramRetriesAndItIsLoggedAtError() {
        start(null);

        assertThat(post(SECRET, message(51, 42, 7, "alice", "/broken")))
                .isEqualTo(new TelegramWebhookHandler.Response(500, "update failed"));

        assertThat(logged(logs, Level.ERROR, "webhook update failed")).isTrue();
    }

    @Test
    void stoppingTheInboundSideRemovesTheHandler() {
        start(null);

        plugin.stopInbound();

        assertThat(plugin.webhookHandler("hook")).isEmpty();
    }
}
