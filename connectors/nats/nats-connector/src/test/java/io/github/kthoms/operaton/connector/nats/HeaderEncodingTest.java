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
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import io.nats.client.Dispatcher;
import io.nats.client.Message;
import io.nats.client.Subscription;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A business key with non-ASCII text (the client library refuses every header value above 0x7F) is published, with
 * the process headers switched on, in every delivery mode: encoded in {@code Operaton-Business-Key}, readable back
 * with {@link HeaderValues#decode(String)}.
 */
class HeaderEncodingTest {

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"AFTER_COMMIT", "IMMEDIATE"})
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void aNonAsciiBusinessKeyIsPublishedEncodedAndReadsBack(String mode) throws Exception {
        String subject = NatsTestServer.unique("header.encoding");
        Subscription subscription = NatsTestServer.client().subscribe(subject);
        NatsTestServer.client().flush(Duration.ofSeconds(2));

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-connector",
                        "Müller-1 100%",
                        Variables.putValue("subject", subject)
                                .putValue("payload", Map.of("a", 1))
                                .putValue("deliveryMode", mode));

        Message message = subscription.nextMessage(Duration.ofSeconds(5));
        assertThat(message).as("the message was published in mode " + mode).isNotNull();
        String header = message.getHeaders().getFirst("Operaton-Business-Key");
        assertThat(header).isEqualTo("M%C3%BCller-1 100%25");
        assertThat(HeaderValues.decode(header)).isEqualTo("Müller-1 100%");
        subscription.unsubscribe();
    }

    @org.junit.jupiter.api.Test
    @Deployment(resources = "bpmn/request-connector.bpmn")
    void aNonAsciiBusinessKeyIsSentEncodedByNatsRequest() throws Exception {
        String subject = NatsTestServer.unique("header.request");
        AtomicReference<String> seen = new AtomicReference<>();
        Dispatcher dispatcher = NatsTestServer.client().createDispatcher(request -> {
            seen.set(request.getHeaders().getFirst("Operaton-Business-Key"));
            NatsTestServer.client().publish(request.getReplyTo(), "ok".getBytes());
        });
        dispatcher.subscribe(subject);
        NatsTestServer.client().flush(Duration.ofSeconds(2));
        try {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "request-connector",
                            "Müller-1",
                            Variables.putValue("subject", subject)
                                    .putValue("question", "q")
                                    .putValue("timeoutMs", 5000));

            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(seen.get()).isEqualTo("M%C3%BCller-1"));
            assertThat(HeaderValues.decode(seen.get())).isEqualTo("Müller-1");
        } finally {
            dispatcher.unsubscribe(subject);
            NatsTestServer.client().closeDispatcher(dispatcher);
        }
    }
}
