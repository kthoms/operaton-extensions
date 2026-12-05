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

import io.github.kthoms.operaton.connector.nats.publisher.NatsDeliveryException;
import io.github.kthoms.operaton.connector.nats.publisher.NatsNoRespondersException;
import io.github.kthoms.operaton.connector.nats.publisher.NatsReplyTimeoutException;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.publisher.ReplyMessage;
import io.nats.client.Dispatcher;
import io.nats.client.impl.Headers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Function;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Request/reply against an embedded engine and a real NATS server. */
class RequestTest {

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    /** Answers the requests on a subject to their reply subject. */
    private static Dispatcher responder(String subject, Function<byte[], byte[]> answer) {
        Dispatcher dispatcher = NatsTestServer.client().createDispatcher(request -> {
            Headers headers = new Headers().add("Answered-By", "responder");
            NatsTestServer.client().publish(request.getReplyTo(), headers, answer.apply(request.getData()));
        });
        dispatcher.subscribe(subject);
        try {
            NatsTestServer.client().flush(Duration.ofSeconds(2));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return dispatcher;
    }

    private static byte[] upper(byte[] request) {
        return new String(request, StandardCharsets.UTF_8)
                .toUpperCase(java.util.Locale.ROOT)
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @Deployment(resources = "bpmn/request-connector.bpmn")
    void connectorReturnsTheReplyBodyAndHeaders() {
        String subject = NatsTestServer.unique("credit.check");
        Dispatcher dispatcher = responder(subject, RequestTest::upper);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "request-connector",
                        Variables.putValue("subject", subject)
                                .putValue("question", "approve?")
                                .putValue("timeoutMs", 5000));

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "answer"))
                .isEqualTo("APPROVE?");
        assertThat(engine.getRuntimeService()
                        .getVariable(instance.getId(), "answerHeaders")
                        .toString())
                .contains("Answered-By=responder");
        NatsTestServer.client().closeDispatcher(dispatcher);
    }

    @Test
    @Deployment(resources = "bpmn/request-delegate.bpmn")
    void delegateWritesTheReplyToLocalVariables() {
        String subject = NatsTestServer.unique("credit.delegate");
        Dispatcher dispatcher = responder(subject, RequestTest::upper);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "request-delegate",
                        Variables.putValue("subject", subject)
                                .putValue("question", "ok")
                                .putValue("timeoutMs", 5000));

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "answer"))
                .isEqualTo("OK");
        NatsTestServer.client().closeDispatcher(dispatcher);
    }

    @Test
    void requestWithoutAnyoneListeningFailsAtOnceAsNoResponders() {
        long started = System.nanoTime();
        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .request(
                                OutboundMessage.builder(NatsTestServer.unique("nobody.listens"))
                                        .build(),
                                Duration.ofSeconds(10),
                                true))
                .isInstanceOf(NatsNoRespondersException.class)
                .hasMessageContaining("no responders");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void requestToASilentResponderTimesOut() {
        String subject = NatsTestServer.unique("silent");
        Dispatcher dispatcher = NatsTestServer.client().createDispatcher(request -> {});
        dispatcher.subscribe(subject);
        try {
            NatsTestServer.client().flush(Duration.ofSeconds(2));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .request(OutboundMessage.builder(subject).build(), Duration.ofMillis(500), true))
                .isInstanceOf(NatsReplyTimeoutException.class)
                .hasMessageContaining("No reply");
        NatsTestServer.client().closeDispatcher(dispatcher);
    }

    @Test
    void bytesReplyIsReturnedAsBytesAndTextReplyRejectsInvalidUtf8() {
        String subject = NatsTestServer.unique("binary");
        byte[] binary = {(byte) 0xff, (byte) 0xfe, 0x00, 0x01};
        Dispatcher dispatcher = responder(subject, request -> binary);

        ReplyMessage bytes = PLUGIN.getServers()
                .get("main")
                .publisher()
                .request(OutboundMessage.builder(subject).build(), Duration.ofSeconds(5), false);
        assertThat((byte[]) bytes.body()).isEqualTo(binary);

        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .request(OutboundMessage.builder(subject).build(), Duration.ofSeconds(5), true))
                .isInstanceOf(NatsDeliveryException.class)
                .hasMessageContaining("not valid UTF-8");
        NatsTestServer.client().closeDispatcher(dispatcher);
    }

    @Test
    void aJetStreamMessageCannotBeRequested() {
        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .request(OutboundMessage.builder("a.b").jetStream(true).build(), Duration.ofSeconds(1), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("core NATS request");
    }
}
