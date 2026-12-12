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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks while it connects (an endpoint that accepts connections and never answers) must not
 * block the server lookup or a publish through another server of the same plugin.
 */
class PluginSlowStartTest {

    static final StuckServer STUCK = new StuckServer();
    static final NatsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static NatsConnectorPlugin plugin() {
        NatsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setServers(Map.of(
                "main",
                NatsTestServer.config("main"),
                "slow",
                ServerConfig.builder("slow")
                        .url(STUCK.url())
                        .connectionTimeout(Duration.ofSeconds(60))
                        .build()));
        plugin.setDefaultServer("main");
        plugin.setSubscriptions(List.of(NatsSubscription.builder("slow").server("slow").stream("NEVER_ANSWERS")
                .durable("never")
                .filterSubject("never.answers")
                .onPoison(io.github.kthoms.operaton.connector.nats.consumer.PoisonHandling.TERMINATE)
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @Test
    void aPublishAndTheServerLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
        String subject = "slowstart." + NatsTestServer.unique("s");
        String stream = NatsTestServer.createStream("slowstart", subject);
        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        PLUGIN.startConsumers(engine.getProcessEngine());
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        starter.start();
        // the consumer is registered before it starts and the endpoint accepted its connection: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> STUCK.connections() > 0);
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            PLUGIN.getServers()
                    .get("main")
                    .publisher()
                    .sendNow(OutboundMessage.builder(subject).text("hello").build());
            assertThat(PLUGIN.getPublishDelegate()).isNotNull();
        });
        assertThat(NatsTestServer.messages(stream)).isEqualTo(1);
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the blocked connection fail: the start ends (a server that is not reachable does not fail the start,
        // the worker keeps retrying) and its consumer stays registered until the plugin is closed
        STUCK.close();
        starter.join(90_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isNull();
        assertThat(PLUGIN.getConsumers()).hasSize(1);
        PLUGIN.close();
        assertThat(PLUGIN.getConsumers()).isEmpty();
    }
}
