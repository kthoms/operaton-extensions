/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Outbound;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * What happens to a delivery that fails after the transaction committed: it is logged and reported to the failure
 * handler, never lost silently; a full queue is thrown to the committing caller in mode THROW (the commit stays).
 */
class AfterCommitFailureTest {

    private final List<ProcessEngine> engines = new ArrayList<>();
    private final List<AwsEventbridgePlugin> plugins = new ArrayList<>();

    @AfterEach
    void close() {
        engines.forEach(ProcessEngine::close);
        plugins.forEach(AwsEventbridgePlugin::close);
    }

    private ProcessEngine engine(AwsEventbridgePlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = ProcessSupport.id("after-commit");
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        List<ProcessEnginePlugin> list = new ArrayList<>();
        list.add(new ConnectProcessEnginePlugin());
        list.add(plugin);
        configuration.setProcessEnginePlugins(list);
        configuration.setBeans(new HashMap<>());
        ProcessEngine engine = configuration.buildProcessEngine();
        engines.add(engine);
        plugins.add(plugin);
        return engine;
    }

    private static AwsEventbridgePlugin plugin(String endpoint) {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        plugin.setEndpoint(endpoint);
        plugin.setRegion("us-east-1");
        plugin.setAccessKey("a");
        plugin.setSecretKey("b");
        plugin.setRequestTimeoutMillis(5000);
        plugin.setApiCallTimeoutMillis(8000);
        plugin.setMaxCallDurationMillis(10000);
        return plugin;
    }

    private static Map<String, Object> variables() {
        Map<String, Object> variables = EngineSupport.variables(EngineSupport.putEventsInputs(), Map.of());
        variables.put("source", "s");
        variables.put("detailType", "t");
        variables.put("detail", Map.of("k", "v"));
        return variables;
    }

    private static String model(String id) {
        return EngineSupport.model(
                id, false, "eventbridge-put-events", EngineSupport.putEventsInputs(), Map.of(), null);
    }

    @Test
    void aFailedDeliveryIsLoggedAtErrorWithTheCauseAndNeverTheDetail() {
        try (StubEventbridge stub = new StubEventbridge();
                LogCapture log = new LogCapture()) {
            stub.reply(new StubEventbridge.Reply(400, "AccessDeniedException", "{\"message\":\"secret-detail-text\"}"));
            ProcessEngine engine = engine(plugin(stub.endpoint()));
            String id = ProcessSupport.id("ac");
            ProcessSupport.deploy(engine, id, model(id));
            Map<String, Object> variables = variables();
            variables.put("detail", Map.of("password", "secret-detail-text-2"));

            ProcessSupport.start(engine, id, variables);

            await().atMost(Duration.ofSeconds(10)).until(() -> log.text().contains("was NOT delivered"));
            assertThat(log.text())
                    .contains("ERROR")
                    .contains("PutEvents of 1 event(s)")
                    .contains("AccessDeniedException")
                    .doesNotContain("secret-detail-text");
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }

    @Test
    void aCustomFailureHandlerReceivesTheWorkAndTheFailure() {
        try (StubEventbridge stub = new StubEventbridge()) {
            stub.entries("!MalformedDetail");
            List<String> reported = new CopyOnWriteArrayList<>();
            AwsEventbridgePlugin plugin = plugin(stub.endpoint());
            plugin.setDeliveryFailureHandler((Outbound work, AwsDeliveryException failure) ->
                    reported.add(work.description() + " | " + failure.getMessage()));
            ProcessEngine engine = engine(plugin);
            String id = ProcessSupport.id("ac");
            ProcessSupport.deploy(engine, id, model(id));

            ProcessSupport.start(engine, id, variables());

            await().atMost(Duration.ofSeconds(10)).until(() -> !reported.isEmpty());
            assertThat(reported)
                    .singleElement()
                    .asString()
                    .contains("PutEvents of 1 event(s)")
                    .contains("entry 0: MalformedDetail");
        }
    }

    @Test
    void aFullQueueIsThrownToTheCommittingCallerInThrowModeAndTheCommitStays() throws Exception {
        try (HangingEndpoint hanging = new HangingEndpoint()) {
            AwsEventbridgePlugin plugin = plugin(hanging.url());
            plugin.setDeliveryFailureMode("THROW");
            plugin.setAfterCommitThreads(1);
            plugin.setAfterCommitQueueCapacity(1);
            plugin.setAfterCommitShutdownTimeoutMillis(500);
            ProcessEngine engine = engine(plugin);
            String id = ProcessSupport.id("ac");
            ProcessSupport.deploy(engine, id, model(id));
            AtomicInteger committed = new AtomicInteger();

            // 1st: taken by the only thread (blocks on the hanging endpoint), 2nd: waits in the queue, 3rd: rejected
            ProcessSupport.start(engine, id, variables());
            await().atMost(Duration.ofSeconds(5)).until(() -> hanging.accepted() == 1);
            ProcessSupport.start(engine, id, variables());
            assertThatThrownBy(() -> {
                        ProcessSupport.start(engine, id, variables());
                        committed.incrementAndGet();
                    })
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageContaining("was not queued for sending: the after-commit queue is full or closed");

            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processDefinitionKey(id)
                            .finished()
                            .count())
                    .as("the commit stays: three instances finished")
                    .isEqualTo(3);
        }
    }

    @Test
    void closingReportsTheDeliveriesThatCouldNotBeSentWithinTheShutdownTimeout() throws Exception {
        List<String> reported = new CopyOnWriteArrayList<>();
        try (HangingEndpoint hanging = new HangingEndpoint();
                LogCapture log = new LogCapture()) {
            AwsEventbridgePlugin plugin = plugin(hanging.url());
            plugin.setAfterCommitShutdownTimeoutMillis(300);
            plugin.setDeliveryFailureHandler((work, failure) -> reported.add(failure.getMessage()));
            ProcessEngine engine = engine(plugin);
            String id = ProcessSupport.id("ac");
            ProcessSupport.deploy(engine, id, model(id));
            ProcessSupport.start(engine, id, variables());
            await().atMost(Duration.ofSeconds(5)).until(() -> hanging.accepted() == 1);

            plugin.close();

            await().atMost(Duration.ofSeconds(10)).until(() -> !reported.isEmpty());
            // the running send did not finish within the timeout: it was interrupted and reported, and closing said so
            assertThat(reported).singleElement().asString().contains("PutEvents");
            assertThat(log.text()).contains("ERROR").contains("did not finish within");
        }
    }
}
