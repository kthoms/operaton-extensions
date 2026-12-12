/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.nats.publisher.NatsDeliveryException;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Every failure of a send is a {@link NatsDeliveryException}: after the commit it reaches the failure handler (the
 * transaction cannot be undone), immediately it fails the transaction as a delivery failure. The failure here is a
 * {@code RuntimeException} of the client library that is not one of the exceptions the publisher knew: a timeout so
 * long that the library's own arithmetic overflows.
 */
class PublishFailureTest {

    static final List<NatsDeliveryException> HANDLED = new CopyOnWriteArrayList<>();

    static final NatsServers SERVERS = new NatsServers(
            Map.of("main", NatsTestServer.config("main")), null, (message, failure) -> HANDLED.add(failure));

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        SERVERS.close();
        PLUGIN.close();
    }

    private static OutboundMessage overflowing() {
        // positive, so the message is valid; the library cannot represent it in nanoseconds
        return OutboundMessage.builder("a.b")
                .text("x")
                .timeout(Duration.ofSeconds(Long.MAX_VALUE / 2))
                .build();
    }

    @Test
    void anImmediateSendTurnsAnyRuntimeExceptionOfTheLibraryIntoADeliveryFailureWithoutLibraryText() {
        assertThatThrownBy(() -> SERVERS.get("main").publisher().sendNow(overflowing()))
                .isInstanceOf(NatsDeliveryException.class)
                .hasCauseInstanceOf(RuntimeException.class)
                .hasMessageContaining("Publishing to subject 'a.b'")
                .satisfies(NoValueLeakTest::assertNoMarker)
                .satisfies(e -> assertThat(e.getMessage())
                        .endsWith(e.getCause().getClass().getSimpleName()));
    }

    @Test
    void anAfterCommitSendThatFailsWithARuntimeExceptionReachesTheFailureHandler() {
        HANDLED.clear();

        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute((CommandContext context) -> {
            SERVERS.get("main").publisher().sendAfterCommit(overflowing());
            return null;
        });

        // the publish runs on a sender thread after the commit
        await().atMost(Duration.ofSeconds(15)).until(() -> !HANDLED.isEmpty());
        assertThat(HANDLED)
                .as("the failure handler was called once, after the commit")
                .hasSize(1);
        assertThat(HANDLED.get(0).getCause()).isInstanceOf(RuntimeException.class);
    }
}
