/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.PoisonHandling;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.AzureDeliveryException;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/**
 * Real failed calls against Azurite: a wrong account key and a bad SAS signature. Neither the key nor the signature
 * reaches an exception (the whole cause chain), a failure handler, an incident message or a log line.
 */
class AuthFailureTest {

    static final String WRONG_KEY =
            java.util.Base64.getEncoder().encodeToString("WRONG-KEY-VALUE-NOT-THE-REAL-ONE".getBytes());
    static final String BAD_SIGNATURE = "BADSIGNATUREVALUE123";
    static final String BAD_SAS = "sv=2020-08-04&ss=q&srt=sco&sp=rwdlacu&se=2099-01-01T00:00:00Z&sig=" + BAD_SIGNATURE;

    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();

    static QueueConnectionConfig wrongKey() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setAccountKey(WRONG_KEY);
        return config;
    }

    static QueueConnectionConfig badSas() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setAccountKey(null);
        config.setSasToken(BAD_SAS);
        return config;
    }

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setConnections(Map.of("azure", wrongKey(), "sas", badSas()));
        plugin.setDefaultConnection("azure");
        plugin.setDeliveryFailureHandler((message, failure) -> FAILURES.add(failure));
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static void assertClean(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage()))
                    .doesNotContain(WRONG_KEY)
                    .doesNotContain(AzuriteSupport.KEY)
                    .doesNotContain(BAD_SIGNATURE)
                    .doesNotContain("sig=")
                    .doesNotContain("RequestId");
        }
    }

    @Test
    void aWrongAccountKeyFailsWith403AndLeaksNothing() {
        try (QueueConnectionRegistry registry =
                new QueueConnectionRegistry(Map.of("k", wrongKey()), null, DeliveryFailureHandler.logging())) {
            assertThatThrownBy(() -> registry.connection("k").peek("some-queue", 1))
                    .isInstanceOf(AzureStorageQueueException.class)
                    .hasMessageContaining("HTTP 403")
                    .hasNoCause()
                    .satisfies(AuthFailureTest::assertClean);
        }
    }

    @Test
    void aBadSasSignatureFailsWith403AndLeaksNothing() {
        try (QueueConnectionRegistry registry =
                new QueueConnectionRegistry(Map.of("s", badSas()), null, DeliveryFailureHandler.logging())) {
            assertThatThrownBy(() -> registry.connection("s").receive("some-queue", 1, Duration.ofSeconds(5)))
                    .isInstanceOf(AzureStorageQueueException.class)
                    .hasMessageContaining("HTTP 403")
                    .satisfies(AuthFailureTest::assertClean);
        }
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void anIncidentCarriesNoKeyOrSignature() {
        for (String connection : new String[] {"azure", "sas"}) {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "receive-delegate",
                                    Variables.putValue("queue", "some-queue").putValue("connection", connection)))
                    .hasMessageContaining("HTTP 403")
                    .satisfies(AuthFailureTest::assertClean);
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void anAfterCommitSendThatIsRefusedIsReportedWithoutKeyAndTheInstanceCompletes() {
        FAILURES.clear();
        try (LogCapture log = LogCapture.ofConnector()) {
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-delegate",
                            Variables.putValue("queue", "some-queue").putValue("message", "PAYLOAD-MARKER"))
                    .getId();
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processInstanceId(id)
                            .finished()
                            .count())
                    .isEqualTo(1);
            await().atMost(Duration.ofSeconds(20)).until(() -> !FAILURES.isEmpty());
            assertThat(FAILURES.get(0)).hasMessageContaining("HTTP 403");
            assertClean(FAILURES.get(0));
            assertThat(log.text()).doesNotContain("PAYLOAD-MARKER").doesNotContain(WRONG_KEY);
        }
    }

    @Test
    void thePollerWarnsWithoutKeyOrSignatureWhenTheQueueIsGone() {
        // a good key, a queue that exists at start and is deleted while the consumer polls
        QueueConnectionConfig good = AzuriteSupport.config();
        String queue = AzuriteSupport.newQueueWithPoison();
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
        plugin.setConnections(Map.of("g", good));
        plugin.setSubscriptions(List.of(InboundSubscription.builder("s")
                .queue(queue)
                .startProcess("p")
                .onPoison(PoisonHandling.DROP)
                .pollInterval(Duration.ofMillis(100))
                .build()));
        try (LogCapture log = LogCapture.ofConnector()) {
            org.operaton.bpm.engine.ProcessEngine started =
                    new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration()
                            .setProcessEngineName("auth-poller")
                            .setJdbcUrl("jdbc:h2:mem:auth-poller;DB_CLOSE_DELAY=-1")
                            .setJobExecutorActivate(false)
                            .setDatabaseSchemaUpdate("true")
                            .buildProcessEngine();
            try {
                plugin.startConsumers(started);
                AzuriteSupport.admin(queue).delete();
                await().atMost(Duration.ofSeconds(20)).until(() -> log.has(Level.WARN, "HTTP 404 QueueNotFound"));
                assertThat(log.text()).doesNotContain(AzuriteSupport.KEY).doesNotContain("RequestId");
                assertThat(plugin.getConsumers()).hasSize(1);
            } finally {
                plugin.close();
                started.close();
            }
        }
    }

    @Test
    void theCredentialKindIsLoggedAtInfoWithoutAValue() {
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(QueueConnection.class);
        Level before = logger.getLevel();
        logger.setLevel(Level.INFO);
        try (LogCapture log = new LogCapture(QueueConnection.class.getName())) {
            try (QueueConnectionRegistry registry =
                    new QueueConnectionRegistry(Map.of("k", wrongKey()), null, DeliveryFailureHandler.logging())) {
                registry.connection("k");
            }
            assertThat(log.has(Level.INFO, "authenticates with the shared account key"))
                    .isTrue();
            assertThat(log.text()).doesNotContain(WRONG_KEY);
        } finally {
            logger.setLevel(before);
        }
    }
}
