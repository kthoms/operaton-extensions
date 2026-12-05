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

import io.nats.client.Message;
import io.nats.client.Subscription;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** The documented publish parameters {@code processHeaders}, {@code traceparent} and {@code tracestate}. */
class PublishOptionsTest {

    static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    static final String OTHER_TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-00";

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private Message publish(VariableMap variables) throws Exception {
        String subject = NatsTestServer.unique("options");
        Subscription subscription = NatsTestServer.client().subscribe(subject);
        NatsTestServer.client().flush(Duration.ofSeconds(2));
        try {
            engine.getRuntimeService()
                    .startProcessInstanceByKey("publish-options", "bk-opt", variables.putValue("subject", subject));
            Message message = subscription.nextMessage(Duration.ofSeconds(5));
            assertThat(message).as("a message on the subscription").isNotNull();
            return message;
        } finally {
            subscription.unsubscribe();
        }
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void processHeadersFalseOmitsAllOperatonHeaders() throws Exception {
        Message message = publish(Variables.putValue("processHeaders", false));

        assertThat(message.getHeaders()).isNull();
    }

    /** The business key must not reach every consumer unasked: the sibling connectors do not send it either. */
    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void processHeadersAreOffByDefaultSoTheBusinessKeyIsNotSent() throws Exception {
        Message message = publish(Variables.createVariables());

        assertThat(message.getHeaders()).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void processHeadersTrueSendsTheOperatonHeaders() throws Exception {
        Message message = publish(Variables.putValue("processHeaders", true));

        assertThat(message.getHeaders().getFirst("Operaton-Business-Key")).isEqualTo("bk-opt");
        assertThat(message.getHeaders().containsKey("Operaton-Process-Instance-Id"))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void processHeadersFalseStillPropagatesTheTraceContext() throws Exception {
        Message message = publish(Variables.putValue("processHeaders", false).putValue("traceparent", TRACEPARENT));

        assertThat(message.getHeaders().containsKey("Operaton-Process-Instance-Id"))
                .isFalse();
        assertThat(message.getHeaders().getFirst("traceparent")).isEqualTo(TRACEPARENT);
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void theTraceContextOfTheProcessVariablesIsPropagatedByDefault() throws Exception {
        Message message = publish(Variables.putValue("traceparent", TRACEPARENT).putValue("tracestate", "vendor=a"));

        assertThat(message.getHeaders().getFirst("traceparent")).isEqualTo(TRACEPARENT);
        assertThat(message.getHeaders().getFirst("tracestate")).isEqualTo("vendor=a");
        assertThat(message.getHeaders().containsKey("Operaton-Business-Key")).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void theParametersWinOverTheProcessVariables() throws Exception {
        Message message = publish(Variables.putValue("traceparent", TRACEPARENT)
                .putValue("tracestate", "vendor=a")
                .putValue("paramTraceparent", OTHER_TRACEPARENT)
                .putValue("paramTracestate", "vendor=b"));

        assertThat(message.getHeaders().getFirst("traceparent")).isEqualTo(OTHER_TRACEPARENT);
        assertThat(message.getHeaders().getFirst("tracestate")).isEqualTo("vendor=b");
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void aTraceStateWithoutATraceParentIsNotSent() throws Exception {
        Message message = publish(Variables.putValue("tracestate", "vendor=a"));

        assertThat(message.getHeaders())
                .as("no process headers by default, no trace context")
                .isNull();
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void aNonAsciiTraceStateVariableIsNotPropagatedButDoesNotFailThePublish() throws Exception {
        Message message =
                publish(Variables.putValue("traceparent", TRACEPARENT).putValue("tracestate", "gr\u00f6\u00dfe"));

        assertThat(message.getHeaders().getFirst("traceparent")).isEqualTo(TRACEPARENT);
        assertThat(message.getHeaders().containsKey("tracestate")).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void anInvalidTraceParentVariableIsNotPropagatedButDoesNotFailThePublish() throws Exception {
        Message message = publish(Variables.putValue("traceparent", "not-a-traceparent"));

        assertThat(message.getHeaders()).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/publish-options.bpmn")
    void anInvalidTraceParentParameterFailsTheTaskAndPublishesNothing() throws Exception {
        String subject = NatsTestServer.unique("options.invalid");
        Subscription subscription = NatsTestServer.client().subscribe(subject);
        NatsTestServer.client().flush(Duration.ofSeconds(2));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "publish-options",
                                Variables.putValue("subject", subject).putValue("paramTraceparent", "00-short")))
                .hasStackTraceContaining("not a W3C traceparent");

        assertThat(subscription.nextMessage(Duration.ofSeconds(1))).isNull();
        subscription.unsubscribe();
    }
}
