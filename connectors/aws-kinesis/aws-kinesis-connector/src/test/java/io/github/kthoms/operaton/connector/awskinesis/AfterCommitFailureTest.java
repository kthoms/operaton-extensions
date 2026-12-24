/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.awskinesis.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.awskinesis.outbound.OutboundMessage;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * What happens to after-commit records that cannot be delivered, in a real engine: a put Kinesis refuses (LocalStack),
 * and a sender held up by an endpoint that does not answer (a local stub server that accepts the request and withholds
 * the answer), so the queue fills and the shutdown has to abandon what is still queued.
 */
class AfterCommitFailureTest {

    /** Records every call of the failure handler. */
    static final class Recording implements DeliveryFailureHandler {
        final List<AwsDeliveryException> failures = new CopyOnWriteArrayList<>();
        final List<AwsDeliveryException> rejected = new CopyOnWriteArrayList<>();
        final List<OutboundMessage> messages = new CopyOnWriteArrayList<>();

        @Override
        public void onFailure(OutboundMessage message, AwsDeliveryException failure) {
            messages.add(message);
            failures.add(failure);
        }

        @Override
        public void onRejected(OutboundMessage message, AwsDeliveryException failure) {
            messages.add(message);
            rejected.add(failure);
        }
    }

    private final List<ProcessEngine> engines = new ArrayList<>();
    private final List<AwsKinesisConnectorPlugin> plugins = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer silent;

    @BeforeEach
    void startSilentEndpoint() throws IOException {
        silent = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        silent.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        silent.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                // the endpoint takes the request and withholds the answer until the test ends
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        silent.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        plugins.forEach(AwsKinesisConnectorPlugin::close);
        engines.forEach(ProcessEngine::close);
        silent.stop(0);
    }

    private ProcessEngine engine(String name, AwsKinesisConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> list = new ArrayList<>();
        list.add(new ConnectProcessEnginePlugin());
        list.add(plugin);
        configuration.setProcessEnginePlugins(list);
        configuration.setBeans(new HashMap<>());
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/put-record.bpmn")
                .deploy();
        engines.add(engine);
        plugins.add(plugin);
        return engine;
    }

    /** A plugin whose connection is the silent endpoint: one sender thread, one queue slot. */
    private AwsKinesisConnectorPlugin silentPlugin(long shutdownTimeoutMillis) {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint("http://127.0.0.1:" + silent.getAddress().getPort());
        config.setRegion("eu-west-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        config.setApiCallAttemptTimeout(Duration.ofSeconds(50));
        config.setApiCallTimeout(Duration.ofSeconds(55));
        config.setSocketTimeout(Duration.ofSeconds(50));
        config.setCheckpointStore(AwsConnectionConfig.CheckpointStoreType.MEMORY);
        AwsKinesisConnectorPlugin plugin = new AwsKinesisConnectorPlugin();
        plugin.setConnections(Map.of("aws", config));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setAfterCommitShutdownTimeoutMillis(shutdownTimeoutMillis);
        return plugin;
    }

    private static void put(ProcessEngine engine, String stream, String payload) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-record",
                        Variables.putValue("stream", stream)
                                .putValue("payload", payload)
                                .putValue("partition", "k"));
    }

    /** One record held up by the endpoint (the sender thread waits), one more in the only queue slot. */
    private void fillTheSender(ProcessEngine engine) {
        put(engine, "orders", "first");
        await().atMost(Duration.ofSeconds(10)).until(() -> requests.get() == 1);
        put(engine, "orders", "second");
    }

    @Test
    void aPutKinesisRefusesAfterTheCommitGoesToTheFailureHandler() {
        LocalStackSupport.ensureStarted();
        Recording handler = new Recording();
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setDeliveryFailureHandler(handler);
        ProcessEngine engine = engine("kinesis-aftercommit-missing", plugin);

        put(engine, "no-such-stream-" + System.nanoTime(), "payload-secret-555");

        await().atMost(Duration.ofSeconds(30)).until(() -> handler.failures.size() == 1);
        AwsDeliveryException failure = handler.failures.get(0);
        assertThat(failure).isInstanceOf(AwsDeliveryException.class);
        assertThat(failure.getMessage()).contains("ResourceNotFoundException").doesNotContain("payload-secret-555");
        assertThat(handler.messages.get(0).stream()).startsWith("no-such-stream-");
        assertThat(handler.rejected).isEmpty();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .as("the transaction committed; only the record is lost")
                .isEqualTo(1);
    }

    @Test
    void aFullQueueIsLoggedAsNotDeliveredWithModeLogAndTheCommandCompletes() {
        AwsKinesisConnectorPlugin plugin = silentPlugin(1000);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.LOG);
        ProcessEngine engine = engine("kinesis-aftercommit-full-log", plugin);
        fillTheSender(engine);

        try (LogCapture log = new LogCapture()) {
            assertThatCode(() -> put(engine, "orders", "third")).doesNotThrowAnyException();
            assertThat(log.text())
                    .contains("ERROR")
                    .contains("was NOT delivered")
                    .contains("not queued")
                    .doesNotContain("third");
        }
    }

    @Test
    void aFullQueueIsThrownToTheCommitterWithModeThrowAndTheCommitStays() {
        AwsKinesisConnectorPlugin plugin = silentPlugin(1000);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        ProcessEngine engine = engine("kinesis-aftercommit-full-throw", plugin);
        fillTheSender(engine);

        assertThatThrownBy(() -> put(engine, "orders", "third"))
                .hasStackTraceContaining(AwsDeliveryException.class.getName())
                .hasStackTraceContaining("not queued");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .as("the three instances committed, the exception comes after the commit")
                .isEqualTo(3);
    }

    @Test
    void closeReportsAPutStillQueuedAfterTheShutdownTimeoutAsAbandoned() {
        Recording handler = new Recording();
        AwsKinesisConnectorPlugin plugin = silentPlugin(500);
        plugin.setDeliveryFailureHandler(handler);
        ProcessEngine engine = engine("kinesis-aftercommit-abandoned", plugin);
        fillTheSender(engine);

        plugin.close();

        assertThat(handler.failures)
                .as("the queued record is reported, not dropped silently")
                .anySatisfy(failure -> assertThat(failure.getMessage()).contains("shut down"));
        assertThat(handler.messages)
                .anySatisfy(message -> assertThat(message.stream()).isEqualTo("orders"));
    }
}
