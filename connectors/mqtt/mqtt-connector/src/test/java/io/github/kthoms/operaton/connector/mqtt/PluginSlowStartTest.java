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
package io.github.kthoms.operaton.connector.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks while it connects (an endpoint that accepts connections and never answers) must not
 * block the broker lookup or a publish through another broker of the same plugin.
 */
class PluginSlowStartTest {

    static final StuckBroker STUCK = new StuckBroker();
    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setBrokers(Map.of(
                "main",
                MosquittoBroker.config("main"),
                "slow",
                BrokerConfig.builder("slow", "localhost")
                        .port(STUCK.port())
                        .clientIdPrefix(MosquittoBroker.unique("slow"))
                        .connectTimeout(Duration.ofSeconds(60))
                        .recoveryInterval(Duration.ofMillis(300))
                        .build()));
        plugin.setDefaultBroker("main");
        plugin.setSubscriptions(List.of(MqttSubscription.builder("slow")
                .broker("slow")
                .topicFilter("never/answers")
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @Test
    void aPublishAndTheBrokerLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
        String topic = MosquittoBroker.unique("slowstart");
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

        try (Collector collector = MosquittoBroker.collect(topic)) {
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .publishNow(OutboundMessage.builder(topic).text("hello").build());
                assertThat(PLUGIN.getPublishDelegate()).isNotNull();
            });
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> collector.messages().size() == 1);
        }
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the blocked connection fail: the start ends (a broker that is not reachable does not fail the start,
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
