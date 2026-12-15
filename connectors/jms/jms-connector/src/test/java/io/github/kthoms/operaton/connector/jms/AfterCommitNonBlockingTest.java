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
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The after-commit send runs on the plugin's own sender threads: the engine command that committed returns although
 * the broker does not answer, and closing the plugin reports every message that was still unsent.
 */
class AfterCommitNonBlockingTest {

    static final StuckBroker STUCK = new StuckBroker();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final JmsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static JmsConnectorPlugin plugin() {
        JmsConnectorPlugin plugin = new JmsConnectorPlugin();
        plugin.setBrokers(
                Map.of("main", BrokerConfig.builder("main", STUCK.factory()).build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> FAILED.add(message.destination() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void theCommitReturnsWhileTheSendIsStuckAndCloseReportsTheUnsentMessages() {
        // the broker takes its client calls for 30 s: a send inside the COMMITTED listener would block that long
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (String destination : List.of("stuck-1", "stuck-2", "stuck-3")) {
                engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "send-connector",
                                Variables.putValue("destination", destination).putValue("payload", "x"));
            }
        });
        // the committed commands finished; the first message is on the wire, the others wait for the only thread
        await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);
        assertThat(FAILED).isEmpty();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("send-connector")
                        .finished()
                        .count())
                .isEqualTo(3);

        PLUGIN.close();
        STUCK.close();

        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("stuck-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("stuck-3", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
