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
import io.nats.client.Message;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The subscription setting {@code tenant-id}: the start is resolved in that tenant only. */
class InboundTenantTest {

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private NatsProcessConsumer consumer;
    private Deployment deployment;

    @AfterEach
    void cleanUp() {
        if (consumer != null) {
            consumer.close();
        }
        if (deployment != null) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private NatsSubscription.Builder subscription(String stream, String subject, String dlq, String tenant) {
        return NatsSubscription.builder("tenant-" + tenant).stream(stream)
                .durable("engine-" + NatsTestServer.unique("d"))
                .filterSubject(subject)
                .deadLetterSubject(dlq)
                .ackWait(Duration.ofSeconds(5))
                .maxAttempts(2)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .tenantId(tenant);
    }

    private void start(NatsSubscription subscription) {
        consumer = NatsProcessConsumer.create(
                subscription, PLUGIN.getServers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(10));
        consumer.start();
    }

    @Test
    void aMessageStartsTheProcessOfTheConfiguredTenantAndNoOtherTenantIsUsed() {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .tenantId("acme")
                .addClasspathResource("bpmn/wait-task.bpmn")
                .deploy();
        String id = NatsTestServer.unique("tn");
        String subject = "orders." + id;
        String dlq = "dlq." + id;
        String stream = NatsTestServer.createStream("orders", subject);
        String dlqStream = NatsTestServer.createStream("dlq", dlq);

        start(subscription(stream, subject, dlq, "acme").build());
        NatsTestServer.publish(subject, "{\"orderId\":\"t-1\"}");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("t-1")
                                .tenantIdIn("acme")
                                .count())
                        .isEqualTo(1));
        consumer.close();

        // a second subscription for a tenant that has no such definition: engine failure, retried, then poison
        String id2 = NatsTestServer.unique("tn");
        String subject2 = "orders." + id2;
        String dlq2 = "dlq." + id2;
        String stream2 = NatsTestServer.createStream("orders", subject2);
        String dlqStream2 = NatsTestServer.createStream("dlq", dlq2);
        start(subscription(stream2, subject2, dlq2, "other").build());
        NatsTestServer.publish(subject2, "{\"orderId\":\"t-2\"}");

        List<Message> dead = NatsTestServer.read(dlqStream2, dlq2, Duration.ofSeconds(10));
        assertThat(dead).hasSize(1);
        assertThat(new String(dead.get(0).getData(), StandardCharsets.UTF_8)).contains("t-2");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("t-2")
                        .count())
                .isZero();
        assertThat(NatsTestServer.read(dlqStream, dlq, Duration.ofSeconds(1))).isEmpty();
    }
}
