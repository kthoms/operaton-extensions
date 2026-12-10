/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection.Destination;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusConnectorPlugin;
import io.github.kthoms.operaton.connector.azureservicebus.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureservicebus.EngineSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The after-commit batches of {@link MessageSender} against real engine commands: nothing is kept after a rollback,
 * a commit that lands after the connection closed is reported to the failure handler, and a message registered after
 * the engine closed the command context is still sent, with a warning.
 */
class AfterCommitBatchTest {

    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AzureServiceBusConnectorPlugin PLUGIN = EngineSupport.plugin();
    static final AzureConnectionRegistry REGISTRY = new AzureConnectionRegistry(
            Map.of("azure", EmulatorSupport.connectionConfig()), null, (message, failure) -> FAILURES.add(failure));

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        REGISTRY.close();
    }

    private static OutboundMessage message(String queue, String body) {
        return new OutboundMessage(
                Destination.queue(queue),
                java.util.UUID.randomUUID().toString(),
                body,
                Map.of(),
                null,
                null,
                null,
                null,
                null);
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
        int before = FAILURES.size();

        assertThatThrownBy(() -> execute(ctx -> {
                    sender.sendAfterCommit(connection, message("send-rollback", "never"));
                    sender.sendAfterCommit(connection, message("send-rollback", "never either"));
                    assertThat(sender.pendingBatches()).isEqualTo(1);
                    throw new IllegalStateException("boom");
                }))
                .hasMessageContaining("boom");

        assertThat(sender.pendingBatches()).isZero();
        assertThat(FAILURES).hasSize(before);
        assertThat(EmulatorSupport.queueStaysEmpty("send-rollback", Duration.ofSeconds(3)))
                .isTrue();
    }

    @Test
    void aCommitThatLandsAfterTheConnectionClosedIsReportedToTheFailureHandler() {
        AzureConnectionRegistry own = new AzureConnectionRegistry(
                Map.of("azure", EmulatorSupport.connectionConfig()), null, (message, failure) -> FAILURES.add(failure));
        MessageSender sender = own.sender();
        AzureConnection connection = own.connection("azure");
        int before = FAILURES.size();

        execute(ctx -> {
            sender.sendAfterCommit(connection, message("send-rollback", "too late"));
            // the connection closes between the registration and the commit
            connection.close();
            return null;
        });

        await().atMost(Duration.ofSeconds(10)).until(() -> FAILURES.size() > before);
        assertThat(FAILURES.get(before))
                .hasMessageContaining("queue 'send-rollback'")
                .hasMessageContaining("connection 'azure'")
                .hasMessageContaining("is closed")
                .hasMessageNotContaining("too late");
        assertThat(sender.pendingBatches()).isZero();
        own.close();
    }

    @Test
    void aMessageRegisteredAfterTheCommandContextClosedIsStillSentAndLoggedAtWarn() {
        MessageSender sender = REGISTRY.sender();
        AzureConnection connection = REGISTRY.connection("azure");
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(MessageSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            execute(ctx -> {
                sender.sendAfterCommit(connection, message("send-late-batch", "early"));
                ctx.getTransactionContext()
                        .addTransactionListener(
                                TransactionState.COMMITTING,
                                c -> sender.sendAfterCommit(connection, message("send-late-batch", "late")));
                return null;
            });

            List<ServiceBusReceivedMessage> received =
                    EmulatorSupport.receiveFromQueue("send-late-batch", 2, Duration.ofSeconds(30));
            assertThat(received).extracting(m -> m.getBody().toString()).containsExactlyInAnyOrder("early", "late");
            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).contains("after the engine closed its command context");
            });
            assertThat(sender.pendingBatches()).isZero();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
