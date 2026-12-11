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
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.DeploymentBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The failure paths of long polling at a real boundary (a Bot API server, an embedded engine): offset ordering while an
 * update is retried, a poller that is stopped in the middle of a retry, a failing button answer, and the bot token in
 * every log line of every failure path.
 */
class InboundResilienceTest {

    private static final String TOKEN = "111:resilience-token";

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void capture() {
        logs = InboundSupport.capture();
        api = new FakeBotApi();
        FlakyDelegate.FAILURES.set(0);
        FlakyDelegate.EXECUTIONS.set(0);
    }

    @AfterEach
    void shutDown() {
        FlakyDelegate.FAILURES.set(0);
        plugin.close();
        engine.close();
        api.close();
        InboundSupport.release(logs);
    }

    private void start(String baseUrl, int maxHandlingAttempts) {
        TelegramBotConfig bot = Engines.bot(api, TOKEN);
        if (baseUrl != null) {
            bot.setBaseUrl(baseUrl);
        }
        bot.setInboundMode(InboundMode.POLLING);
        bot.setMaxHandlingAttempts(maxHandlingAttempts);
        plugin = Engines.plugin(Map.of("main", bot), InboundSupport.routes());
        engine = Engines.build(plugin);
        DeploymentBuilder deployment = engine.getRepositoryService().createDeployment();
        for (String resource : InboundSupport.DEPLOYED.split(" ")) {
            deployment.addClasspathResource(resource);
        }
        deployment.deploy();
    }

    private long count(String processKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(processKey)
                .count();
    }

    private boolean polledWithOffset(long offset) {
        return api.countWhere("getUpdates", c -> c.text().contains("\"offset\":" + offset + ",")) > 0;
    }

    private void assertNoTokenInAnyLog() {
        assertThat(logs.list).isNotEmpty();
        for (ILoggingEvent event : logs.list) {
            String everything =
                    event.getFormattedMessage() + "\n" + ThrowableProxyUtil.asString(event.getThrowableProxy());
            assertThat(everything)
                    .as("log event: %s", event.getFormattedMessage())
                    .doesNotContain(TOKEN);
            assertThat(everything)
                    .as("log event: %s", event.getFormattedMessage())
                    .doesNotContain("resilience-token");
        }
    }

    @Test
    void theOffsetStaysPutWhileAnUpdateIsRetriedAndMovesOnlyAfterItWasHandled() {
        FlakyDelegate.FAILURES.set(Integer.MAX_VALUE);
        start(null, 1);

        api.addUpdate(message(3101, 42, 7, "alice", "/flaky"));

        await().atMost(Duration.ofSeconds(10)).until(() -> FlakyDelegate.EXECUTIONS.get() >= 3);
        assertThat(polledWithOffset(3102)).isFalse();
        assertThat(api.unconfirmedUpdates()).isEqualTo(1);
        assertThat(count("flaky-start")).isZero();
        assertThat(plugin.poller("main").orElseThrow().offset()).isNull();

        FlakyDelegate.FAILURES.set(0);

        await().atMost(Duration.ofSeconds(10)).until(() -> count("flaky-start") == 1);
        await().atMost(Duration.ofSeconds(10)).until(() -> polledWithOffset(3102));
        assertThat(api.unconfirmedUpdates()).isZero();
        assertThat(plugin.poller("main").orElseThrow().offset()).isEqualTo(3102L);
    }

    @Test
    void aPollerStoppedInTheMiddleOfARetryEndsInTimeAndTheUpdateStaysUnconfirmed() throws InterruptedException {
        FlakyDelegate.FAILURES.set(Integer.MAX_VALUE);
        start(null, 1);
        api.addUpdate(message(3201, 42, 7, "alice", "/flaky"));
        await().atMost(Duration.ofSeconds(10)).until(() -> FlakyDelegate.EXECUTIONS.get() >= 2);

        plugin.stopInbound();

        assertThat(plugin.poller("main")).isEmpty();
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("did not stop"));
        int executions = FlakyDelegate.EXECUTIONS.get();
        Thread.sleep(200);
        assertThat(FlakyDelegate.EXECUTIONS.get()).isEqualTo(executions);
        assertThat(api.unconfirmedUpdates()).isEqualTo(1);
        assertThat(count("flaky-start")).isZero();
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("is dropped"));
    }

    @Test
    void aShortPollThatFindsNothingPausesForTheRetryBackoffInsteadOfCallingAgainAtOnce() throws InterruptedException {
        TelegramBotConfig bot = Engines.bot(api, TOKEN);
        bot.setInboundMode(InboundMode.POLLING);
        bot.setRetryBackoff(Duration.ofMillis(300));
        plugin = Engines.plugin(Map.of("main", bot), InboundSupport.routes());
        engine = Engines.build(plugin);

        Thread.sleep(1200);

        // without the pause the fake (30 ms per empty poll) would be called about 40 times in 1.2 s
        assertThat(api.calls("getUpdates").size()).isBetween(2, 7);
        api.addUpdate(InboundSupport.message(4001, 555, 31, null, "feedback: still delivered"));
        await().atMost(Duration.ofSeconds(5)).until(() -> api.unconfirmedUpdates() == 0);
    }

    @Test
    void aPollerCannotBeStartedTwiceAndStoppingItTwiceIsHarmless() {
        start(null, 3);
        UpdatePollerHandle poller = new UpdatePollerHandle(plugin.poller("main").orElseThrow());

        assertThatThrownBy(poller::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already started");
        assertThat(poller.stop()).isTrue();
        assertThat(poller.stop()).isTrue();
    }

    @Test
    void aFailingButtonAnswerIsLoggedAtWarnAndNeverRetriedAndTheCorrelationStands() {
        api.script(
                "answerCallbackQuery", 400, "{\"ok\":false,\"error_code\":400,\"description\":\"query is too old\"}");
        start(null, 3);
        ProcessInstance order =
                engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "5001"));
        api.addUpdate(callback(3301, "cb-old", 7, "alice", "approve:5001"));
        api.addUpdate(message(3302, 42, 7, "alice", "/ticket after the failed answer"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(order.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(api.calls("answerCallbackQuery")).hasSize(1);
        assertThat(logged(logs, Level.WARN, "answering the button press failed"))
                .isTrue();
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("is dropped"));
        await().atMost(Duration.ofSeconds(10)).until(() -> polledWithOffset(3303));
        assertThat(api.unconfirmedUpdates()).isZero();
        assertNoTokenInAnyLog();
    }

    @Test
    void theBotTokenIsInNoLogLineOfAnyPollFailureOrPoisonUpdate() {
        api.script(
                "getUpdates",
                502,
                "{\"ok\":false,\"error_code\":502,\"description\":\"Bad Gateway for bot" + TOKEN + "\"}");
        api.script("getUpdates", 200, "this is not json " + TOKEN);
        FlakyDelegate.FAILURES.set(2);
        start(null, 2);

        api.addUpdate(message(3401, 42, 7, "alice", "/broken"));
        api.addUpdate(message(3402, 42, 7, "alice", "/flaky"));
        api.addUpdate(message(3403, 42, 7, "alice", "/ticket last"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);
        assertThat(count("flaky-start")).isEqualTo(1);
        assertThat(logged(logs, Level.ERROR, "polling failed")).isTrue();
        assertThat(logged(logs, Level.ERROR, "update 3401 failed 2 times and is dropped"))
                .isTrue();
        assertNoTokenInAnyLog();
    }

    @Test
    void theBotTokenIsInNoLogLineWhenTheBotApiCannotBeReached() {
        // nothing listens on port 1: the request URL (which carries the token) is what a transport error may quote
        start("http://127.0.0.1:1", 3);

        await().atMost(Duration.ofSeconds(10)).until(() -> logged(logs, Level.ERROR, "polling failed"));

        assertNoTokenInAnyLog();
    }

    /** Reaches the poller through its public API only. */
    private static final class UpdatePollerHandle {
        private final io.github.kthoms.operaton.connector.telegram.inbound.UpdatePoller poller;

        UpdatePollerHandle(io.github.kthoms.operaton.connector.telegram.inbound.UpdatePoller poller) {
            this.poller = poller;
        }

        void start() {
            poller.start();
        }

        boolean stop() {
            return poller.stop(Duration.ofSeconds(5));
        }
    }
}
