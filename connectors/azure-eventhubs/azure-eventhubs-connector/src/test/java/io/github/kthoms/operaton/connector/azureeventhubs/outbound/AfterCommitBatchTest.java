/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnection;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureeventhubs.EngineSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The after-commit batches of {@link MessageSender} against real engine commands and the emulator: nothing is kept
 * after a rollback, a commit that lands after the connection closed is reported to the failure handler, and an event
 * registered after the engine closed the command context is still sent, with a warning.
 */
class AfterCommitBatchTest {

    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();
    static final AzureConnectionRegistry REGISTRY = new AzureConnectionRegistry(
            Map.of("azure", EmulatorSupport.connectionConfig()), null, (message, failure) -> FAILURES.add(failure));

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        REGISTRY.close();
        PLUGIN.close();
    }

    private static OutboundMessage event(String body) {
        return new OutboundMessage(EmulatorSupport.OUT, UUID.randomUUID().toString(), body, Map.of(), null, null, null);
    }

    private static <T> T execute(Command<T> command) {
        return ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getCommandExecutorTxRequired()
                .execute(command);
    }

    @Test
    void aRolledBackCommandLeavesNoBatchBehindAndSendsNothing() {
        MessageSender sender = REGISTRY.sender();
        AzureConnection connection = REGISTRY.connection("azure");
        String token = "tok-" + UUID.randomUUID();
        int before = FAILURES.size();

        assertThatThrownBy(() -> execute(ctx -> {
                    sender.sendAfterCommit(connection, event(token + " never"));
                    sender.sendAfterCommit(connection, event(token + " never either"));
                    assertThat(sender.pendingBatches()).isEqualTo(1);
                    throw new IllegalStateException("boom");
                }))
                .hasMessageContaining("boom");

        assertThat(sender.pendingBatches()).isZero();
        assertThat(FAILURES).hasSize(before);
        assertThat(EmulatorSupport.read(EmulatorSupport.OUT, token, Duration.ofSeconds(3)))
                .isEmpty();
    }

    @Test
    void aCommitThatLandsAfterTheConnectionClosedIsReportedToTheFailureHandler() {
        AzureConnectionRegistry own = new AzureConnectionRegistry(
                Map.of("azure", EmulatorSupport.connectionConfig()), null, (message, failure) -> FAILURES.add(failure));
        MessageSender sender = own.sender();
        AzureConnection connection = own.connection("azure");
        int before = FAILURES.size();

        execute(ctx -> {
            sender.sendAfterCommit(connection, event("too late"));
            // the connection closes between the registration and the commit
            connection.close();
            return null;
        });

        await().atMost(Duration.ofSeconds(10)).until(() -> FAILURES.size() > before);
        assertThat(FAILURES.get(before))
                .hasMessageContaining("event hub '" + EmulatorSupport.OUT + "'")
                .hasMessageContaining("connection 'azure'")
                .hasMessageContaining("is closed")
                .hasMessageNotContaining("too late");
        assertThat(sender.pendingBatches()).isZero();
        own.close();
    }

    @Test
    void anEventRegisteredAfterTheCommandContextClosedIsStillSentAndLoggedAtWarn() {
        MessageSender sender = REGISTRY.sender();
        AzureConnection connection = REGISTRY.connection("azure");
        String token = "tok-" + UUID.randomUUID();
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(MessageSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            execute(ctx -> {
                sender.sendAfterCommit(connection, event(token + " early"));
                ctx.getTransactionContext()
                        .addTransactionListener(
                                TransactionState.COMMITTING,
                                c -> sender.sendAfterCommit(connection, event(token + " late")));
                return null;
            });

            assertThat(EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 2))
                    .extracting(EmulatorSupport.Received::body)
                    .containsExactlyInAnyOrder(token + " early", token + " late");
            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).contains("after the engine closed its command context");
            });
        } finally {
            logger.detachAppender(appender);
        }
    }
}
