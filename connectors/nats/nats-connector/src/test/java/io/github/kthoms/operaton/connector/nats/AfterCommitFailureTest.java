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
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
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

/** A server that cannot be reached: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILED_SUBJECTS = new CopyOnWriteArrayList<>();
    static final NatsConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static NatsConnectorPlugin unreachable() {
        NatsConnectorPlugin plugin = new NatsConnectorPlugin();
        plugin.setServers(Map.of(
                "main",
                ServerConfig.builder("main")
                        .url("nats://localhost:1")
                        .username("secret-user")
                        .password("s3cr3t")
                        .connectionTimeout(Duration.ofSeconds(2))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED_SUBJECTS.add(message.subject()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-connector",
                        Variables.putValue("subject", "lost.event").putValue("payload", "x"));

        // the publish runs on a sender thread after the command returned
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(FAILED_SUBJECTS).containsExactly("lost.event"));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void sendNowReportsTheFailureWithoutCredentials() {
        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder("q.x").build()))
                .isInstanceOf(NatsDeliveryException.class)
                .hasMessageContaining("Cannot connect to NATS server 'main'")
                .hasMessageNotContaining("s3cr3t");
        assertThat(PLUGIN.getServers().get("main").config().toString()).doesNotContain("s3cr3t");
    }
}
