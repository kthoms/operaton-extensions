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
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that publishes through the plugin: the publish
 * needs {@code getBrokers()}, so closing must not hold a lock that the lookup needs.
 */
class PluginShutdownTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-publish.bpmn")
    void closeWhileAHandlerPublishesDoesNotBlockTheLookupAndThePublishGoesOut() throws Exception {
        BlockingDelegate.reset();
        PluginPublishDelegate.plugin = PLUGIN;
        String inbound = MosquittoBroker.unique("shutdown-in");
        String target = MosquittoBroker.unique("shutdown-target");
        PLUGIN.setSubscriptions(List.of(MqttSubscription.builder("shutdown")
                .topicFilter(inbound)
                .startProcess("blocked-publish")
                .variable("topic", "const:" + target)
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());

        try (Collector collector = MosquittoBroker.collect(target)) {
            MosquittoBroker.publish(inbound, "{\"hello\":\"world\"}");
            await().atMost(Duration.ofSeconds(30)).until(() -> BlockingDelegate.entered() >= 1);

            // the shutdown timeout is the default 15 s: the handler is released only after close() is under way
            Thread closer = new Thread(PLUGIN::close, "test-closer");
            long start = System.nanoTime();
            closer.start();
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> PLUGIN.getConsumers().isEmpty());
            // close() is waiting for the handler now; the lookup the handler needs must not wait for close()
            assertTimeoutPreemptively(
                    Duration.ofSeconds(5), () -> assertThat(PLUGIN.getBrokers()).isNotNull());
            BlockingDelegate.open();
            closer.join(20_000);

            assertThat(closer.isAlive()).as("close() still waiting after 20 s").isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(14));
            // the handler finished its engine call and its publish went out
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> collector.messages().size() == 1);
            assertThat(Collector.text(collector.messages().get(0))).isEqualTo("hello");
        }
    }
}
