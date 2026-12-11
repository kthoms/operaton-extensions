/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static io.github.kthoms.operaton.connector.telegram.InboundSupport.callback;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.logged;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.message;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.DeploymentBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** Long polling end to end: a Bot API server with updates, the poller, real routes and an embedded engine. */
class InboundPollingTest {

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
        plugin.close();
        engine.close();
        api.close();
        InboundSupport.release(logs);
    }

    private void start(int maxHandlingAttempts) {
        TelegramBotConfig bot = Engines.bot(api, "111:poll-token");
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

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private ProcessInstance only(String processKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(processKey)
                .singleResult();
    }

    private boolean polledWithOffset(long offset) {
        return api.countWhere("getUpdates", c -> c.text().contains("\"offset\":" + offset + ",")) > 0;
    }

    @Test
    void aCommandStartsAProcessWithTheMappedVariablesAndTheOffsetMovesPastIt() {
        start(3);

        api.addUpdate(message(1001, 42, 7, "alice", "/ticket printer is on fire"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);
        ProcessInstance ticket = only("support-ticket");
        assertThat(ticket.getBusinessKey()).isEqualTo("1001");
        assertThat(variable(ticket, "subject")).isEqualTo("printer is on fire");
        assertThat(variable(ticket, "requester")).isEqualTo(7L);
        assertThat(variable(ticket, "chatId")).isEqualTo(42L);
        assertThat(variable(ticket, "username")).isEqualTo("alice");
        await().atMost(Duration.ofSeconds(10)).until(() -> polledWithOffset(1002));
        assertThat(api.unconfirmedUpdates()).isZero();
        List<FakeBotApi.Call> all = api.calls();
        assertThat(all.get(0).method()).isEqualTo("deleteWebhook");
        assertThat(all.get(0).text()).isEqualTo("{\"drop_pending_updates\":false}");
        assertThat(api.calls("getUpdates").get(0).text())
                .isEqualTo("{\"timeout\":0,\"limit\":100,\"allowed_updates\":[\"message\",\"callback_query\"]}");
    }

    @Test
    void aButtonPressCorrelatesToTheWaitingInstanceAndIsAnswered() {
        start(3);
        ProcessInstance order =
                engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "4711"));
        ProcessInstance other =
                engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "4712"));
        assertThat(api.calls("sendMessage")).hasSize(2);
        assertThat(api.calls("sendMessage").get(0).text())
                .contains("\"callback_data\":\"approve:4711\"")
                .contains("\"callback_data\":\"reject:4711\"");

        api.addUpdate(callback(2001, "cb-1", 7, "alice", "approve:4711"));

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(order.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(order.getId())
                        .variableName("decision")
                        .singleResult()
                        .getValue())
                .isEqualTo("approve");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(order.getId())
                        .variableName("approver")
                        .singleResult()
                        .getValue())
                .isEqualTo("alice");
        assertThat(engine.getRuntimeService().getActiveActivityIds(other.getId()))
                .containsExactly("decision");
        assertThat(count("late-start")).isZero();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !api.calls("answerCallbackQuery").isEmpty());
        assertThat(api.calls("answerCallbackQuery")).hasSize(1);
        assertThat(api.calls("answerCallbackQuery").get(0).text())
                .isEqualTo("{\"callback_query_id\":\"cb-1\",\"text\":\"Recorded\"}");
    }

    @Test
    void aButtonThatIsNoLongerValidIsAnsweredWithAnAlertAndStartsNothing() {
        start(3);
        engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "4711"));

        api.addUpdate(callback(2101, "cb-stale", 7, "alice", "approve:9999"));

        await().atMost(Duration.ofSeconds(10))
                .until(() -> !api.calls("answerCallbackQuery").isEmpty());
        assertThat(api.calls("answerCallbackQuery").get(0).text())
                .isEqualTo("{\"callback_query_id\":\"cb-stale\",\"text\":\"This request is no longer open\","
                        + "\"show_alert\":true}");
        // the message start event of late-start has the same message name, and a correlating route must not reach it
        assertThat(count("late-start")).isZero();
        assertThat(count("order-approval")).isEqualTo(1);
    }

    @Test
    void aSenderThatIsNotAllowedIsDroppedWithAWarningAndTheOffsetStillMoves() {
        start(3);
        ProcessInstance order =
                engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "4711"));

        api.addUpdate(callback(2201, "cb-intruder", 99, "mallory", "approve:4711"));
        api.addUpdate(message(2202, 666, 7, "alice", "/ticket from the wrong chat"));

        await().atMost(Duration.ofSeconds(10)).until(() -> polledWithOffset(2203));
        assertThat(engine.getRuntimeService().getActiveActivityIds(order.getId()))
                .containsExactly("decision");
        assertThat(count("support-ticket")).isZero();
        assertThat(api.calls("answerCallbackQuery")).isEmpty();
        assertThat(logs.list.stream()
                        .filter(e -> e.getLevel() == Level.WARN)
                        .filter(e -> e.getFormattedMessage().contains("sender is not allowed"))
                        .count())
                .isEqualTo(2);
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("mallory"));
    }

    @Test
    void aRedeliveredUpdateInTheSameBatchStartsOnlyOneProcess() {
        start(3);

        api.addUpdate(message(2301, 42, 7, "alice", "/ticket first"));
        api.addUpdate(message(2301, 42, 7, "alice", "/ticket second"));
        api.addUpdate(message(2302, 42, 7, "alice", "/ticket third"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 2);
        List<Object> subjects =
                engine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("support-ticket")
                        .list()
                        .stream()
                        .map(i -> variable(i, "subject"))
                        .toList();
        assertThat(subjects).containsExactlyInAnyOrder("first", "third");
    }

    @Test
    void anUpdateThatKeepsFailingIsDroppedAfterTheConfiguredAttemptsAndTheNextOneIsHandled() {
        start(2);

        api.addUpdate(message(2401, 42, 7, "alice", "/broken"));
        api.addUpdate(message(2402, 42, 7, "alice", "/ticket after the poison"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);
        assertThat(logged(logs, Level.ERROR, "update 2401 failed 2 times and is dropped"))
                .isTrue();
        assertThat(logs.list.stream()
                        .filter(e -> e.getFormattedMessage().contains("update 2401 failed (attempt 1/2)"))
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).until(() -> polledWithOffset(2403));
        assertThat(api.unconfirmedUpdates()).isZero();
    }

    @Test
    void anUpdateWithoutAValueTheRouteMapsIsDroppedAtOnceWithAnErrorNamingTheUpdate() {
        start(3);

        api.addUpdate(message(2501, 42, 7, null, "/ticket no username"));
        api.addUpdate(message(2502, 42, 7, "alice", "/ticket with username"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);
        assertThat(
                        logged(
                                logs,
                                Level.ERROR,
                                "update 2501 cannot be handled and is dropped: Route 'ticket' maps 'username', but update 2501 does not carry it"))
                .isTrue();
        assertThat(variable(only("support-ticket"), "subject")).isEqualTo("with username");
    }

    @Test
    void aTemporaryEngineFailureIsRetriedUntilItPassesAndDoesNotCountAsAnAttempt() {
        FlakyDelegate.FAILURES.set(3);
        start(1);

        api.addUpdate(message(2601, 42, 7, "alice", "/flaky"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("flaky-start") == 1);
        assertThat(FlakyDelegate.EXECUTIONS.get()).isEqualTo(4);
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("is dropped"));
        assertThat(logs.list.stream()
                        .filter(e -> e.getFormattedMessage().contains("could not be handled right now"))
                        .count())
                .isEqualTo(3);
    }

    @Test
    void aFailedPollIsLoggedAndRetriedAndNoUpdateIsLost() {
        api.script("getUpdates", 500, "{\"ok\":false,\"error_code\":500,\"description\":\"Internal Server Error\"}");
        start(3);

        api.addUpdate(message(2701, 42, 7, "alice", "/ticket after the outage"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);
        assertThat(logged(logs, Level.ERROR, "polling failed")).isTrue();
        assertThat(plugin.poller("main")).isPresent();
    }

    @Test
    void aFreeTextRouteStartsAProcessByMessageStartEvent() {
        start(3);

        api.addUpdate(message(2801, 555, 31, null, "feedback: love the bot"));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("feedback") == 1);
        assertThat(variable(only("feedback"), "feedback")).isEqualTo("love the bot");
    }

    @Test
    void stoppingTheInboundSideEndsPollingAndUpdatesAfterwardsStayUnconfirmed() throws InterruptedException {
        start(3);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !api.calls("getUpdates").isEmpty());

        plugin.stopInbound();
        Thread.sleep(150);
        int polls = api.calls("getUpdates").size();
        api.addUpdate(message(3001, 42, 7, "alice", "/ticket while stopped"));
        Thread.sleep(250);

        assertThat(api.calls("getUpdates")).hasSize(polls);
        assertThat(plugin.poller("main")).isEmpty();
        assertThat(count("support-ticket")).isZero();
        assertThat(api.unconfirmedUpdates()).isEqualTo(1);
    }
}
