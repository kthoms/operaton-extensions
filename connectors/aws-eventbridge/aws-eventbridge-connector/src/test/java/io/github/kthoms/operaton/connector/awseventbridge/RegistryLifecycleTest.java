/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Sleeper;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.http.ExecutableHttpRequest;
import software.amazon.awssdk.http.HttpExecuteRequest;
import software.amazon.awssdk.http.SdkHttpClient;

/** A registry whose constructor fails releases what it created, and chains the cause. */
class RegistryLifecycleTest {

    /** An HTTP client that only records that it was closed. */
    private static final class TrackedHttpClient implements SdkHttpClient {
        final AtomicBoolean closed = new AtomicBoolean();

        @Override
        public ExecutableHttpRequest prepareRequest(HttpExecuteRequest request) {
            throw new UnsupportedOperationException("not implemented: this client is never used to send");
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    @Test
    void aFailureAfterTheHttpClientWasBuiltClosesItAndTheSuppliedDispatcherAndChainsTheCause() {
        TrackedHttpClient http = new TrackedHttpClient();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher();
        IllegalStateException cause = new IllegalStateException("the profile file is unreadable");

        assertThatThrownBy(() -> new AwsEventbridgeRegistry(
                        new AwsEventbridgeConfig(), null, dispatcher, Sleeper.system(), config -> http, config -> {
                            throw cause;
                        }))
                .isInstanceOf(AwsEventbridgeException.class)
                .hasMessage("Cannot set up the EventBridge connection: IllegalStateException")
                .hasCause(cause);

        assertThat(http.closed).as("the HTTP client was closed").isTrue();
        assertThatThrownBy(() -> dispatcher.submit(new IdleTask()))
                .as("the supplied dispatcher was closed")
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void anInvalidConfigurationStillClosesTheSuppliedDispatcherAndKeepsItsOwnException() {
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher();
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setMaxEntries(0);

        assertThatThrownBy(() -> new AwsEventbridgeRegistry(config, null, dispatcher, Sleeper.system()))
                .isInstanceOf(AwsEventbridgeException.class)
                .hasMessageContaining("max-entries must be between 1 and 10")
                .hasNoCause();

        assertThatThrownBy(() -> dispatcher.submit(new IdleTask())).isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void aClosedRegistryRefusesDirectUse() {
        AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(new AwsEventbridgeConfig());
        registry.close();

        assertThatThrownBy(() -> registry.sender().putEventsNow(oneEvent()))
                .isInstanceOf(AwsEventbridgeException.class)
                .hasMessage("The EventBridge registry is closed");
    }

    private static io.github.kthoms.operaton.connector.awseventbridge.outbound.EventBatch oneEvent() {
        return io.github.kthoms.operaton.connector.awseventbridge.outbound.EventBatch.of(
                java.util.List.of(new io.github.kthoms.operaton.connector.awseventbridge.outbound.EventEntry(
                        null, "s", "t", "{}", java.util.List.of(), null, null)),
                io.github.kthoms.operaton.connector.awseventbridge.outbound.Limits.defaults());
    }

    private static final class IdleTask implements AfterCommitDispatcher.Task {
        @Override
        public void run() {}

        @Override
        public String description() {
            return "idle";
        }

        @Override
        public void onAbandoned(RuntimeException reason) {}
    }
}
