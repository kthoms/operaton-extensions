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
package io.github.kthoms.operaton.connector.nats.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.nats.EngineSupport;
import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import io.github.kthoms.operaton.connector.nats.NatsTestServer;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A correlating subscription reaches a waiting instance and nothing else. The same message name is used by a message
 * start event and by an intermediate catch event; without {@code executionsOnly} a message that finds no waiting
 * instance would start a new process through the start event.
 */
@Deployment(resources = "bpmn/both.bpmn")
class CorrelationExecutionsOnlyTest {

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private NatsProcessConsumer consumer;
    private String subject;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private void correlating() {
        String id = NatsTestServer.unique("both");
        subject = "both." + id;
        consumer = NatsProcessConsumer.create(
                NatsSubscription.builder("correlate-both").stream(NatsTestServer.createStream("both", subject))
                        .durable("engine-" + id)
                        .filterSubject(subject)
                        .onPoison(PoisonHandling.TERMINATE)
                        .correlateMessage("start_or_continue")
                        .businessKey("$.orderId")
                        .maxAttempts(1000)
                        .initialBackoff(Duration.ofMillis(100))
                        .maxBackoff(Duration.ofMillis(200))
                        .build(),
                PLUGIN.getServers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(10));
        consumer.start();
    }

    private long startedByTheMessage() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("starts-on-both")
                .count();
    }

    @Test
    void aMessageThatFindsNoWaitingInstanceDoesNotStartOneThroughTheMessageStartEvent() {
        correlating();

        NatsTestServer.publish(subject, "{\"orderId\":\"nobody\"}");

        // the message is delivered and its correlation fails on every attempt; no instance appears
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(startedByTheMessage()).isZero();
            assertThat(engine.getRuntimeService()
                            .createExecutionQuery()
                            .processDefinitionKey("starts-on-both")
                            .count())
                    .isZero();
        });
    }

    @Test
    void aMessageCorrelatesWithTheWaitingCatchEventAndStartsNothing() {
        correlating();
        engine.getRuntimeService().startProcessInstanceByKey("waits-on-both", "k1", Variables.createVariables());

        NatsTestServer.publish(subject, "{\"orderId\":\"k1\"}");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getTaskService()
                                .createTaskQuery()
                                .taskDefinitionKey("BothAfter")
                                .count())
                        .isEqualTo(1));
        assertThat(startedByTheMessage()).isZero();
    }
}
