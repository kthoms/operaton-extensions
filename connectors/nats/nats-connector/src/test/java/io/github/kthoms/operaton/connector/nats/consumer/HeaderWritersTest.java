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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.connector.PublishAction;
import io.github.kthoms.operaton.connector.nats.connector.RequestAction;
import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.Message;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsJetStreamMetaData;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Class-level test of the header writers: every site that writes a header value the client library validates
 * (0x7F and above, CR and LF are refused) is fed hostile text. The values the connector writes of its own accord are
 * encoded and read back; the values the user supplies fail loudly as a parameter error that names no value. A fresh
 * writer that skips the codec shows up here as an exception from the library.
 */
class HeaderWritersTest {

    private static final List<String> HOSTILE = List.of("Müller-1", "größe", "line\r\nbreak", "€😀", "50%");

    /** An execution that returns the text for everything the publish reads. */
    private static DelegateExecution execution(String text) {
        return (DelegateExecution) Proxy.newProxyInstance(
                HeaderWritersTest.class.getClassLoader(),
                new Class<?>[] {DelegateExecution.class},
                (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getProcessInstanceId",
                                "getProcessDefinitionId",
                                "getProcessBusinessKey",
                                "getCurrentActivityId" -> text;
                        case "getVariable", "getVariableLocal" -> null;
                        case "hasVariableLocal" -> false;
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }

    @Test
    void processHeadersAreEncodedForEveryHostileValue() {
        for (String text : HOSTILE) {
            Map<String, Object> parameters = Map.of("subject", "a.b", "processHeaders", true);
            OutboundMessage message = PublishAction.buildMessage(parameters, execution(text));
            Headers headers = message.natsHeaders(); // throws when a value is not accepted by the library
            for (String name : List.of(
                    PublishAction.HEADER_BUSINESS_KEY,
                    PublishAction.HEADER_PROCESS_INSTANCE_ID,
                    PublishAction.HEADER_PROCESS_DEFINITION_ID,
                    PublishAction.HEADER_ACTIVITY_ID)) {
                assertThat(HeaderValues.decode(headers.getFirst(name))).isEqualTo(text);
            }
        }
    }

    @Test
    void processHeadersAreOffByDefault() {
        OutboundMessage message = PublishAction.buildMessage(Map.of("subject", "a.b"), execution("bk"));

        assertThat(message.natsHeaders()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Müller-1", "größe", "line\r\nbreak", "€"})
    void userSuppliedValuesThatCannotBeRepresentedFailAsAParameterErrorWithoutTheValue(String text) {
        List<Map<String, Object>> sites = List.of(
                Map.of("subject", "a.b", "headers", Map.of("X-User", text)),
                Map.of("subject", "a.b", "headers", Map.of("X-User", List.of("ok", text))),
                Map.of("subject", "a.b", "traceparent", PublishActionTraceparent.VALID, "tracestate", text),
                Map.of("subject", "a.b", "jetStream", true, "messageId", text));
        for (Map<String, Object> parameters : sites) {
            assertThatThrownBy(() -> PublishAction.buildMessage(parameters, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("printable ASCII")
                    .hasMessageNotContaining(text)
                    .hasNoCause();
        }
    }

    /** The request shares the publish's message building. */
    @Test
    void theRequestFailsTheSameWayForAUserHeader() {
        NatsServers servers = new NatsServers(
                Map.of(
                        "main",
                        ServerConfig.builder("main").url("nats://localhost:1").build()),
                null,
                io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler.logging());

        assertThatThrownBy(() -> RequestAction.execute(
                        servers, Map.of("subject", "a.b", "headers", Map.of("X-User", "größe")), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("printable ASCII")
                .hasMessageNotContaining("größe");
    }

    @Test
    void theDeadLetterHeadersAreEncodedForEveryHostileReasonSubscriptionAndSubject() {
        for (String text : HOSTILE) {
            NatsSubscription subscription = NatsSubscription.builder("sub-" + text.replaceAll("[\\r\\n]", "")).stream(
                            "S")
                    .durable("d")
                    .filterSubject("a.b")
                    .startProcess("p")
                    .deadLetterSubject("dlq.a")
                    .build();
            Message message = new JetStreamTestMessage(
                    "a." + text.replaceAll("[\\s.*>]", ""), new Headers().add("X-Origin", "ok"), new byte[0]);
            NatsJetStreamMetaData meta = message.metaData();

            Headers headers = NatsProcessConsumer.deadLetterHeaders(
                    subscription, message, meta, new IllegalStateException("reason " + text));

            assertThat(HeaderValues.decode(headers.getFirst(NatsProcessConsumer.DLT_REASON)))
                    .isEqualTo("java.lang.IllegalStateException: reason " + text);
            assertThat(HeaderValues.decode(headers.getFirst(NatsProcessConsumer.DLT_SUBSCRIPTION)))
                    .isEqualTo(subscription.name());
            assertThat(HeaderValues.decode(headers.getFirst(NatsProcessConsumer.DLT_ORIGINAL_SUBJECT)))
                    .isEqualTo(message.getSubject());
            assertThat(headers.getFirst("X-Origin")).isEqualTo("ok");
        }
    }

    @Test
    void aDeadLetterReasonIsCapped() {
        NatsSubscription subscription = NatsSubscription.builder("s").stream("S")
                .durable("d")
                .filterSubject("a.b")
                .startProcess("p")
                .deadLetterSubject("dlq.a")
                .build();
        Message message = new JetStreamTestMessage("a.b", null, new byte[0]);

        Headers headers = NatsProcessConsumer.deadLetterHeaders(
                subscription, message, message.metaData(), new IllegalStateException("ü".repeat(5000)));

        assertThat(headers.getFirst(NatsProcessConsumer.DLT_REASON))
                .hasSizeLessThanOrEqualTo(NatsProcessConsumer.MAX_REASON_LENGTH);
    }

    private static final class PublishActionTraceparent {
        static final String VALID = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    }

    private static NatsSubscription subscription() {
        return NatsSubscription.builder("s").stream("S")
                .durable("d")
                .filterSubject("a.b")
                .startProcess("p")
                .deadLetterSubject("dlq.a")
                .build();
    }

    /** A copied original header the library would refuse again is encoded and named, so a consumer can tell. */
    @Test
    void encodedCopiesOfOriginalHeadersAreMarked() {
        Message message = new JetStreamTestMessage(
                "a.b", new Headers().add("X-Raw", "a\u0001b").add("X-Fine", "100%25"), new byte[0]);

        Headers headers = NatsProcessConsumer.deadLetterHeaders(
                subscription(), message, message.metaData(), new IllegalStateException("r"));

        assertThat(headers.getFirst("X-Raw")).isEqualTo("a%01b");
        assertThat(headers.getFirst("X-Fine"))
                .as("an original value is copied as it is")
                .isEqualTo("100%25");
        assertThat(headers.getFirst(NatsProcessConsumer.DLT_ENCODED_HEADERS)).isEqualTo("X-Raw");
        Message plain = new JetStreamTestMessage("a.b", new Headers().add("X-Fine", "v"), new byte[0]);
        assertThat(NatsProcessConsumer.deadLetterHeaders(
                                subscription(), plain, plain.metaData(), new IllegalStateException("r"))
                        .containsKey(NatsProcessConsumer.DLT_ENCODED_HEADERS))
                .isFalse();
    }

    @Test
    void aDeadLetterThatDoesNotFitIsShrunkInStepsAndGivenUpOnlyWhenTheBodyAloneIsTooLarge() {
        Message message = new JetStreamTestMessage("a.b", new Headers().add("X-Big", "v".repeat(3000)), new byte[0]);
        RuntimeException reason = new IllegalStateException("r".repeat(2000));

        Headers full = NatsProcessConsumer.fittingDeadLetterHeaders(
                subscription(), message, message.metaData(), reason, 100, 1_000_000);
        Headers noOriginals = NatsProcessConsumer.fittingDeadLetterHeaders(
                subscription(), message, message.metaData(), reason, 100, 3_000);
        Headers shortened = NatsProcessConsumer.fittingDeadLetterHeaders(
                subscription(), message, message.metaData(), reason, 100, 1_200);
        Headers none = NatsProcessConsumer.fittingDeadLetterHeaders(
                subscription(), message, message.metaData(), reason, 2_000, 1_200);

        assertThat(full.containsKey("X-Big")).isTrue();
        assertThat(noOriginals.containsKey("X-Big")).isFalse();
        assertThat(noOriginals.getFirst(NatsProcessConsumer.DLT_REASON)).hasSize(NatsProcessConsumer.MAX_REASON_LENGTH);
        assertThat(shortened.containsKey("X-Big")).isFalse();
        assertThat(shortened.getFirst(NatsProcessConsumer.DLT_REASON)).hasSizeLessThanOrEqualTo(128);
        assertThat(none).isNull();
    }

    @Test
    void theDeadLetterMessageIdIsBoundedWhateverTheSubscriptionName() {
        for (String name : new String[] {"s", "x".repeat(2000), "\u00fc".repeat(500), "\uD83D\uDE00".repeat(300)}) {
            NatsSubscription subscription = NatsSubscription.builder(name).stream("S")
                    .durable("d")
                    .filterSubject("a.b")
                    .startProcess("p")
                    .deadLetterSubject("dlq.a")
                    .build();
            Message message = new JetStreamTestMessage("a.b", null, new byte[0]);

            String id = NatsProcessConsumer.deadLetterMessageId(subscription, message.metaData());

            assertThat(id).startsWith("dlt-").endsWith("-S-7").hasSizeLessThan(160);
            assertThat(HeaderValues.isRepresentable(id)).isTrue();
        }
        NatsSubscription a = NatsSubscription.builder("x".repeat(200) + "a").stream("S")
                .durable("d")
                .filterSubject("a.b")
                .startProcess("p")
                .deadLetterSubject("dlq.a")
                .build();
        NatsSubscription b = NatsSubscription.builder("x".repeat(200) + "b").stream("S")
                .durable("d")
                .filterSubject("a.b")
                .startProcess("p")
                .deadLetterSubject("dlq.a")
                .build();
        Message message = new JetStreamTestMessage("a.b", null, new byte[0]);
        assertThat(NatsProcessConsumer.deadLetterMessageId(a, message.metaData()))
                .as("a cut name still tells subscriptions apart")
                .isNotEqualTo(NatsProcessConsumer.deadLetterMessageId(b, message.metaData()));
    }

    @Test
    void shrinkingIsMarkedAndTheEncodedHeadersListIsNeverCutInsideAName() {
        Headers originals = new Headers();
        for (int i = 0; i < 40; i++) {
            originals.add("X-Raw-Header-" + i, "a\u0001b");
        }
        Message message = new JetStreamTestMessage("a.b", originals, new byte[0]);
        RuntimeException reason = new IllegalStateException("r");

        Headers capped =
                NatsProcessConsumer.deadLetterHeaders(subscription(), message, message.metaData(), reason, true, 100);

        assertThat(capped.getFirst(NatsProcessConsumer.DLT_TRUNCATED)).isEqualTo("values");
        String listed = capped.getFirst(NatsProcessConsumer.DLT_ENCODED_HEADERS);
        assertThat(listed).hasSizeLessThanOrEqualTo(100);
        for (String name : listed.split(",")) {
            assertThat(originals.containsKey(name))
                    .as("a whole header name: " + name)
                    .isTrue();
        }
        Headers uncapped = NatsProcessConsumer.deadLetterHeaders(subscription(), message, message.metaData(), reason);
        assertThat(uncapped.containsKey(NatsProcessConsumer.DLT_TRUNCATED)).isFalse();

        // the candidates: dropping the originals is marked "headers", shortening adds "values"
        Message big = new JetStreamTestMessage("a.b", new Headers().add("X-Big", "v".repeat(3000)), new byte[0]);
        List<Headers> candidates = NatsProcessConsumer.deadLetterCandidates(
                subscription(),
                big,
                big.metaData(),
                new IllegalStateException("r".repeat(2000)),
                100,
                1_500,
                "dlt-s-S-7");
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).getFirst(NatsProcessConsumer.DLT_TRUNCATED).split(","))
                .containsExactlyInAnyOrder("headers", "values");
        assertThat(candidates.get(0).containsKey("X-Big")).isFalse();
    }
}
