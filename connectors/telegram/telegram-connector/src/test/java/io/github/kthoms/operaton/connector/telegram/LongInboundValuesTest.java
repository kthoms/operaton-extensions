/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static io.github.kthoms.operaton.connector.telegram.InboundSupport.callback;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.logged;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.map;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.message;
import static io.github.kthoms.operaton.connector.telegram.InboundSupport.route;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.DeploymentBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Text from an update is never cut: a long variable becomes a JSON object value (with Spin) or the update is refused, a
 * long business key or correlation key is refused. Real poller, real Bot API server, embedded engine.
 */
class LongInboundValuesTest {

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void capture() {
        logs = InboundSupport.capture();
        api = new FakeBotApi();
    }

    @AfterEach
    void shutDown() {
        if (plugin != null) {
            plugin.close();
        }
        if (engine != null) {
            engine.close();
        }
        api.close();
        InboundSupport.release(logs);
    }

    private static List<InboundRoute> routes() {
        List<InboundRoute> routes = new ArrayList<>(InboundSupport.routes());
        InboundRoute keyed = route("keyed", UpdateType.MESSAGE);
        keyed.setTextPattern("(?s)/keyed (?<key>.+)");
        keyed.setAllowedChatIds(List.of(42L));
        keyed.setStartProcess("support-ticket");
        keyed.setBusinessKey("group:key");
        routes.add(keyed);
        InboundRoute correlating = route("by-order", UpdateType.MESSAGE);
        correlating.setTextPattern("(?s)/order (?<order>.+)");
        correlating.setAllowedChatIds(List.of(42L));
        correlating.setCorrelateMessage("approval-decision");
        correlating.setCorrelationKeys(map("orderId", "group:order"));
        routes.add(correlating);
        return routes;
    }

    private void start(boolean spin) {
        TelegramBotConfig bot = Engines.bot(api, "111:long-token");
        bot.setInboundMode(InboundMode.POLLING);
        bot.setMaxHandlingAttempts(2);
        plugin = Engines.plugin(Map.of("main", bot), routes());
        engine = spin ? Engines.buildWithSpin(plugin) : Engines.build(plugin);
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

    private ProcessInstance only(String processKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(processKey)
                .singleResult();
    }

    private void awaitConfirmed() {
        await().atMost(Duration.ofSeconds(10)).until(() -> api.unconfirmedUpdates() == 0);
    }

    @Test
    void withoutAJsonSerializerALongTextVariableIsRetriedThenDroppedLoudlyAndNothingStarts() {
        start(false);

        api.addUpdate(message(3001, 555, 31, null, "feedback: " + "x".repeat(2500)));

        awaitConfirmed();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> logged(logs, Level.ERROR, "update 3001 failed 2 times and is dropped"));
        assertThat(logs.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR
                        && e.getFormattedMessage().contains("update 3001 failed (attempt 1/2)"));
        assertThat(logs.list)
                .anyMatch(e -> e.getThrowableProxy() != null
                        && e.getThrowableProxy()
                                .getMessage()
                                .contains("Route 'feedback': variable 'feedback' ('group:text') of update 3001 cannot"
                                        + " be stored: Cannot store a text of 2500 characters (more than 2000, the"
                                        + " string-variable-limit): the engine has no serializer for the data format"
                                        + " application/json"));
        assertThat(count("feedback")).isZero();
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("cut"));
    }

    @Test
    void withoutAJsonSerializerATextOfExactlyTheLimitIsStillAStringVariable() {
        start(false);

        api.addUpdate(message(3002, 555, 31, null, "feedback: " + "y".repeat(2000)));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("feedback") == 1);
        TypedValue value =
                engine.getRuntimeService().getVariableTyped(only("feedback").getId(), "feedback");
        assertThat(value.getValue()).isEqualTo("y".repeat(2000));
        assertThat(value).isNotInstanceOf(ObjectValue.class);
    }

    @Test
    void withAJsonSerializerALongTextVariableIsStoredWholeAsAJsonObjectValue() {
        start(true);
        String longText = "z".repeat(2001) + " — Grüße 😀";

        api.addUpdate(message(3003, 555, 31, null, "feedback: " + longText));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("feedback") == 1);
        String id = only("feedback").getId();
        assertThat(engine.getRuntimeService().getVariable(id, "feedback")).isEqualTo(longText);
        ObjectValue stored = engine.getRuntimeService().getVariableTyped(id, "feedback", false);
        assertThat(stored.getSerializationDataFormat()).isEqualTo("application/json");
    }

    @Test
    void aBusinessKeyWiderThanTheEnginesColumnIsRefusedAndOneOf255CharactersStarts() {
        start(true);

        api.addUpdate(message(3004, 42, 7, "alice", "/keyed " + "k".repeat(256)));
        api.addUpdate(message(3005, 42, 7, "alice", "/keyed " + "b".repeat(255)));

        await().atMost(Duration.ofSeconds(10)).until(() -> count("support-ticket") == 1);
        awaitConfirmed();
        assertThat(only("support-ticket").getBusinessKey()).isEqualTo("b".repeat(255));
        assertThat(logged(
                        logs,
                        Level.ERROR,
                        "Route 'keyed': the business key 'group:key' of update 3004 has 256 characters, more than the"
                                + " 255 the engine stores"))
                .isTrue();
    }

    @Test
    void aCorrelationKeyLongerThanTheLimitIsRefusedInsteadOfFindingNoInstance() {
        start(true);

        api.addUpdate(message(3006, 42, 7, "alice", "/order " + "o".repeat(2001)));

        awaitConfirmed();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> logged(
                        logs,
                        Level.ERROR,
                        "Route 'by-order': correlation key 'orderId' ('group:order') of update 3006 has 2001"
                                + " characters, more than the string-variable-limit of 2000"));
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains("found no instance waiting"));
    }

    @Test
    void aButtonPressThatIsRefusedIsAnsweredWithTheUnmatchedTextAsAnAlert() {
        start(true);
        engine.getRuntimeService().startProcessInstanceByKey("order-approval", Map.of("orderId", "A-1"));

        // the decision route maps 'username', which this press does not carry
        api.addUpdate(callback(3007, "cb-refused", 7, null, "approve:A-1"));

        await().atMost(Duration.ofSeconds(10))
                .until(() -> !api.calls("answerCallbackQuery").isEmpty());
        assertThat(api.calls("answerCallbackQuery").get(0).text())
                .isEqualTo("{\"callback_query_id\":\"cb-refused\",\"text\":\"This request is no longer open\","
                        + "\"show_alert\":true}");
        awaitConfirmed();
        assertThat(api.calls("answerCallbackQuery")).hasSize(1);
        assertThat(count("order-approval")).isEqualTo(1);
    }
}
