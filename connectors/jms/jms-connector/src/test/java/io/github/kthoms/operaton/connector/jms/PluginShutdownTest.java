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
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.jms.ArtemisBroker.Received;
import io.github.kthoms.operaton.connector.jms.consumer.BlockingDelegateAccess;
import io.github.kthoms.operaton.connector.jms.consumer.JmsSubscription;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that sends through the plugin: the send needs
 * {@code getBrokers()}, so closing must not hold a lock that the lookup needs.
 */
class PluginShutdownTest {

    static final JmsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-publish.bpmn")
    void closeWhileAHandlerSendsDoesNotBlockTheLookupAndTheSendGoesOut() throws Exception {
        BlockingDelegateAccess.reset();
        PluginSendDelegate.plugin = PLUGIN;
        String inbound = ArtemisBroker.unique("shutdown-in");
        String target = ArtemisBroker.unique("shutdown-target");
        PLUGIN.setSubscriptions(List.of(JmsSubscription.builder("shutdown")
                .queue(inbound)
                .startProcess("blocked-publish")
                .variable("destination", "const:" + target)
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());

        ArtemisBroker.send(inbound, "{\"hello\":\"world\"}");
        assertThat(BlockingDelegateAccess.entered().await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is the default 15 s: the handler is released only after close() is under way
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConsumers().isEmpty());
        // close() is waiting for the handler now; the lookup the handler needs must not wait for close()
        assertTimeoutPreemptively(
                Duration.ofSeconds(5), () -> assertThat(PLUGIN.getBrokers()).isNotNull());
        BlockingDelegateAccess.release().countDown();
        closer.join(20_000);

        assertThat(closer.isAlive()).as("close() still waiting after 20 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(14));
        // a closed plugin never builds new brokers
        assertThatThrownBy(PLUGIN::getBrokers)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its send went out
        List<Received> sent = ArtemisBroker.read(target, Duration.ofSeconds(10));
        assertThat(sent).singleElement().satisfies(m -> assertThat(m.body()).isEqualTo("hello"));
    }
}
