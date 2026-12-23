/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.core.amqp.exception.AmqpErrorCondition;
import com.azure.core.amqp.exception.AmqpException;
import com.azure.messaging.eventhubs.EventHubProducerAsyncClient;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Failures;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.OutboundMessage;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.Exceptions;

/**
 * The producer cache of a connection without a network: building a producer opens no connection, so the bound, the
 * eviction and the name check run offline. The eviction after a failed send against the emulator is in {@code
 * SendTest}.
 */
class AzureConnectionTest {

    private static final String KEY = "c2VjcmV0c2VjcmV0c2VjcmV0";
    private static final String CS =
            "Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=" + KEY;

    private static AzureConnection connection(int maxEventHubs) {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(CS);
        config.setMaxEventHubs(maxEventHubs);
        config.validate("c");
        return new AzureConnection("c", config);
    }

    @Test
    void theProducerCacheIsBoundedByMaxEventHubsAndACachedHubNeverCountsTwice() {
        AzureConnection connection = connection(2);
        try {
            EventHubProducerAsyncClient a = connection.producer("a");
            connection.producer("b");
            assertThat(connection.producer("a")).isSameAs(a);

            assertThatThrownBy(() -> connection.producer("c"))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("already sends to 2 event hubs")
                    .hasMessageContaining("max-event-hubs")
                    .hasMessageContaining("'c'");
            assertThat(connection.producerEventHubs()).containsExactlyInAnyOrder("a", "b");
        } finally {
            connection.close();
        }
    }

    @Test
    void aDiscardedProducerLeavesTheCacheAndFreesItsPlace() {
        AzureConnection connection = connection(1);
        try {
            EventHubProducerAsyncClient a = connection.producer("a");
            assertThatThrownBy(() -> connection.producer("b")).hasMessageContaining("max-event-hubs");

            assertThat(connection.discardProducer("a", a)).isTrue();
            // a second discard of the same producer, or of one that was replaced, does nothing
            assertThat(connection.discardProducer("a", a)).isFalse();

            EventHubProducerAsyncClient b = connection.producer("b");
            assertThat(b.getEventHubName()).isEqualTo("b");
            assertThat(connection.producerEventHubs()).containsExactly("b");
            EventHubProducerAsyncClient again = connection.producer("b");
            assertThat(connection.discardProducer("b", connection.producer("b")))
                    .isTrue();
            assertThat(connection.discardProducer("b", again)).isFalse();
        } finally {
            connection.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"-a", "a-", "a b", "a/b", "ä", "a#"})
    void anEventHubNameThatBreaksTheNamingRuleIsRefusedWithoutQuotingIt(String name) {
        AzureConnection connection = connection(10);
        try {
            assertThatThrownBy(() -> connection.producer(name))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("naming rule")
                    .hasMessageContaining("not shown");
            assertThatThrownBy(() -> new OutboundMessage(name, "id", "body", Map.of(), null, null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("'" + name + "'");
            assertThat(connection.producerEventHubs()).isEmpty();
        } finally {
            connection.close();
        }
    }

    @Test
    void anEventHubNameIsAtMost256Characters() {
        AzureConnection connection = connection(10);
        try {
            assertThat(connection.producer("h".repeat(256)).getEventHubName()).hasSize(256);
            assertThatThrownBy(() -> connection.producer("h".repeat(257)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("257 characters");
        } finally {
            connection.close();
        }
    }

    @Test
    void aClosedConnectionRefusesProducers() {
        AzureConnection connection = connection(10);
        connection.close();
        assertThatThrownBy(() -> connection.producer("a")).hasMessageContaining("is closed");
    }

    private static final Set<AmqpErrorCondition> UNUSABLE = EnumSet.of(
            AmqpErrorCondition.NOT_FOUND,
            AmqpErrorCondition.ENTITY_DISABLED_ERROR,
            AmqpErrorCondition.UNAUTHORIZED_ACCESS,
            AmqpErrorCondition.PUBLISHER_REVOKED_ERROR,
            AmqpErrorCondition.CONNECTION_FORCED,
            AmqpErrorCondition.CONNECTION_FRAMING_ERROR,
            AmqpErrorCondition.CONNECTION_REDIRECT);

    /** Every AMQP condition is classified, the wrapped ones too; only entity and connection conditions discard. */
    @ParameterizedTest
    @EnumSource(AmqpErrorCondition.class)
    void onlyEntityAndConnectionConditionsMakeAProducerUnusable(AmqpErrorCondition condition) {
        AmqpException failure = new AmqpException(false, condition, "x", null);
        boolean expected = UNUSABLE.contains(condition);
        assertThat(Failures.isEntityOrConnectionFailure(failure)).isEqualTo(expected);
        assertThat(Failures.isEntityOrConnectionFailure(new CompletionException(failure)))
                .isEqualTo(expected);
        assertThat(Failures.isEntityOrConnectionFailure(new IllegalStateException("wrap", failure)))
                .isEqualTo(expected);
    }

    @Test
    void otherFailuresNeverDiscardAProducer() {
        for (Throwable failure : List.of(
                new IllegalStateException("x"), new java.util.concurrent.TimeoutException(), new RuntimeException())) {
            assertThat(Failures.isEntityOrConnectionFailure(failure)).isFalse();
        }
    }

    /**
     * A send whose try timed out reaches the failure handler in several shapes: the connector's own timeout, the
     * client's try timeout after its retries ran out (Reactor's retry-exhausted exception, also with zero retries),
     * each possibly wrapped by a future. Every shape names the timeout, never only a wrapper class, and no message.
     */
    @Test
    void everyShapeOfATimeoutNamesTheTimeoutAndAnExhaustedRetryNamesItsLastAttempt() {
        TimeoutException timeout = new TimeoutException("timed out " + KEY);
        for (Throwable failure : List.of(
                timeout,
                new CompletionException(timeout),
                new ExecutionException(timeout),
                Exceptions.retryExhausted("Retries exhausted: 0/0 " + KEY, timeout),
                new CompletionException(Exceptions.retryExhausted("Retries exhausted: 1/1", timeout)),
                new ExecutionException(Exceptions.retryExhausted("Retries exhausted: 1/1", timeout)))) {
            assertThat(Failures.reason(failure))
                    .as("reason of %s", failure.getClass().getName())
                    .contains("timeout")
                    .doesNotContain(KEY);
        }
        assertThat(Failures.reason(Exceptions.retryExhausted("Retries exhausted: 0/0", timeout)))
                .isEqualTo("retries exhausted (timeout)");
        AmqpException busy = new AmqpException(true, AmqpErrorCondition.SERVER_BUSY_ERROR, "busy " + KEY, null);
        assertThat(Failures.reason(Exceptions.retryExhausted("Retries exhausted: 3/3", busy)))
                .isEqualTo("retries exhausted (AMQP error " + AmqpErrorCondition.SERVER_BUSY_ERROR + ")");
        assertThat(Failures.reason(Exceptions.retryExhausted("Retries exhausted: 0/0", null)))
                .isEqualTo("retries exhausted");
    }

    @Test
    void aCopyWithoutMessagesKeepsTheClassesAndStackTracesButNoText() {
        IllegalArgumentException inner = new IllegalArgumentException("inner " + KEY);
        IllegalStateException outer = new IllegalStateException("outer " + CS, inner);

        RuntimeException copy = Failures.withoutMessages(outer);

        assertThat(copy.getMessage()).contains("IllegalStateException").doesNotContain(KEY);
        assertThat(copy.getStackTrace()).isEqualTo(outer.getStackTrace());
        assertThat(copy.getCause().getMessage())
                .contains("IllegalArgumentException")
                .doesNotContain(KEY);
        assertThat(copy.getCause().getStackTrace()).isEqualTo(inner.getStackTrace());
        assertThat(copy.getCause().getCause()).isNull();
    }

    @Test
    void anUnparsableConnectionStringIsReportedWithACauseThatDoesNotQuoteIt() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString("SharedAccessKey=" + KEY + ";garbage-without-endpoint");
        AzureConnection connection = new AzureConnection("c", config);
        try {
            assertThatThrownBy(() -> connection.producer("a"))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("connection settings are not valid")
                    .satisfies(e -> {
                        assertThat(e.getCause()).isNotNull();
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(String.valueOf(t.getMessage())).doesNotContain(KEY);
                        }
                    });
        } finally {
            connection.close();
        }
    }
}
