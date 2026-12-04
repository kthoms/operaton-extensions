/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.cloudevents.CloudEvent;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Building events from task parameters: defaults, conversions and every refusal, without an engine. */
class EmitActionTest {

    private static final CloudEventTarget TARGET = CloudEventTarget.builder("main")
            .url("http://localhost:9/events")
            .defaultSource("/operaton/orders")
            .build();

    private static Map<String, Object> params(Object... pairs) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            parameters.put((String) pairs[i], pairs[i + 1]);
        }
        return parameters;
    }

    private static CloudEvent build(Object... pairs) {
        return EmitAction.buildEvent(params(pairs), TARGET, null);
    }

    @Test
    void defaultsAreFilledIn() {
        CloudEvent event = build("type", "com.acme.x");

        assertThat(event.getSpecVersion().toString()).isEqualTo("1.0");
        assertThat(event.getId()).hasSize(36);
        assertThat(event.getSource()).isEqualTo(URI.create("/operaton/orders"));
        assertThat(event.getTime()).isNotNull();
        assertThat(event.getData()).isNull();
        assertThat(event.getDataContentType()).isNull();
        assertThat(build("type", "t").getId()).isNotEqualTo(event.getId());
    }

    @Test
    void explicitAttributesWin() {
        CloudEvent event = build(
                "type", "com.acme.x",
                "source", "https://acme.example/orders",
                "id", "fixed-id",
                "subject", "order/9",
                "dataSchema", "https://schemas.acme.example/x");

        assertThat(event.getId()).isEqualTo("fixed-id");
        assertThat(event.getSource()).isEqualTo(URI.create("https://acme.example/orders"));
        assertThat(event.getSubject()).isEqualTo("order/9");
        assertThat(event.getDataSchema()).isEqualTo(URI.create("https://schemas.acme.example/x"));
    }

    @Test
    void timeAcceptsTheCommonTypes() {
        Instant instant = Instant.parse("2026-01-02T03:04:05Z");
        assertThat(build("type", "t", "time", instant).getTime()).isEqualTo(instant.atOffset(ZoneOffset.UTC));
        assertThat(build("type", "t", "time", Date.from(instant)).getTime())
                .isEqualTo(instant.atOffset(ZoneOffset.UTC));
        assertThat(build("type", "t", "time", "2026-01-02T04:04:05+01:00")
                        .getTime()
                        .toInstant())
                .isEqualTo(instant);
        assertThatThrownBy(() -> build("type", "t", "time", "yesterday"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'time'")
                .hasMessageContaining("yesterday");
        assertThatThrownBy(() -> build("type", "t", "time", 5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'time'");
    }

    @Test
    void dataIsConvertedAccordingToItsType() {
        assertThat(new String(
                        build("type", "t", "data", Map.of("a", 1)).getData().toBytes(), StandardCharsets.UTF_8))
                .isEqualTo("{\"a\":1}");
        assertThat(build("type", "t", "data", Map.of("a", 1)).getDataContentType())
                .isEqualTo("application/json");
        assertThat(new String(
                        build("type", "t", "data", List.of(1, 2)).getData().toBytes(), StandardCharsets.UTF_8))
                .isEqualTo("[1,2]");
        assertThat(new String(build("type", "t", "data", 42).getData().toBytes(), StandardCharsets.UTF_8))
                .isEqualTo("42");
        assertThat(new String(
                        build("type", "t", "data", "{\"ok\":true}").getData().toBytes(), StandardCharsets.UTF_8))
                .isEqualTo("{\"ok\":true}");
        CloudEvent text = build("type", "t", "data", "hello", "dataContentType", "text/plain");
        assertThat(new String(text.getData().toBytes(), StandardCharsets.UTF_8)).isEqualTo("hello");
        assertThat(text.getDataContentType()).isEqualTo("text/plain");
        CloudEvent bytes =
                build("type", "t", "data", new byte[] {1, 2, 3}, "dataContentType", "application/octet-stream");
        assertThat(bytes.getData().toBytes()).containsExactly(1, 2, 3);
        assertThat(build("type", "t", "data", "{\"v\":1}", "dataContentType", "application/vnd.acme+json")
                        .getDataContentType())
                .isEqualTo("application/vnd.acme+json");
    }

    @Test
    void dataThatCannotBeSentIsRefusedWithAMessageThatNamesTheParameter() {
        assertThatThrownBy(() -> build("type", "t", "data", "not json"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'data' is declared as application/json")
                .hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> build("type", "t", "data", Map.of("a", 1), "dataContentType", "text/plain"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("serialized to JSON")
                .hasMessageContaining("text/plain");
        assertThatThrownBy(() -> build("type", "t", "data", new Object()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'data' of type java.lang.Object is not supported");
        assertThatThrownBy(() -> build("type", "t", "dataContentType", "text/plain"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'dataContentType' is set but there is no 'data'");
    }

    @Test
    void requiredAttributesAreRequired() {
        assertThatThrownBy(() -> build("subject", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parameter 'type' is required");
        assertThatThrownBy(() -> build("type", " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parameter 'type' is required");
        CloudEventTarget noSource =
                CloudEventTarget.builder("bare").url("http://localhost:9/e").build();
        assertThatThrownBy(() -> EmitAction.buildEvent(params("type", "t"), noSource, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parameter 'source' is required")
                .hasMessageContaining("'bare'");
        assertThatThrownBy(() -> build("type", "t", "source", "http://bad host/"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'source' is not a valid URI reference");
    }

    @Test
    void extensionsOfAllTheSpecifiedTypesAreAccepted() {
        Map<String, Object> extensions = new HashMap<>();
        extensions.put("text", "v");
        extensions.put("flag", true);
        extensions.put("count", 7);
        extensions.put("small", (short) 3);
        extensions.put("big", 2_000_000_000L);
        extensions.put("link", URI.create("https://x.example/"));
        extensions.put("stamp", OffsetDateTime.parse("2026-01-02T03:04:05Z"));
        extensions.put("blob", new byte[] {9});

        CloudEvent event = build("type", "t", "extensions", extensions);

        assertThat(event.getExtension("text")).isEqualTo("v");
        assertThat(event.getExtension("flag")).isEqualTo(true);
        assertThat(event.getExtension("count")).isEqualTo(7);
        assertThat(event.getExtension("small")).isEqualTo(3);
        assertThat(event.getExtension("big")).isEqualTo(2_000_000_000);
        assertThat(event.getExtension("link")).isEqualTo(URI.create("https://x.example/"));
        assertThat(event.getExtension("stamp")).isEqualTo(OffsetDateTime.parse("2026-01-02T03:04:05Z"));
        assertThat(event.getExtensionNames()).hasSize(8);
    }

    @Test
    void invalidExtensionsAreRefused() {
        assertThatThrownBy(() -> build("type", "t", "extensions", Map.of("Bad_Name", "x")))
                .hasMessageContaining("extension name 'Bad_Name' is invalid");
        assertThatThrownBy(() -> build("type", "t", "extensions", Map.of("averyveryverylongextensionname", "x")))
                .hasMessageContaining("is invalid");
        assertThatThrownBy(() -> build("type", "t", "extensions", Map.of("subject", "x")))
                .hasMessageContaining("'subject' is a context attribute");
        assertThatThrownBy(() -> build("type", "t", "extensions", Map.of("big", 3_000_000_000L)))
                .hasMessageContaining("does not fit the 32-bit Integer");
        assertThatThrownBy(() -> build("type", "t", "extensions", Map.of("odd", 1.5)))
                .hasMessageContaining("unsupported type java.lang.Double");
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("nothing", null);
        assertThatThrownBy(() -> build("type", "t", "extensions", withNull)).hasMessageContaining("has no value");
        assertThatThrownBy(() -> build("type", "t", "extensions", "x")).hasMessageContaining("must be a map");
    }

    @Test
    void processContextNeedsAProcess() {
        assertThatThrownBy(() -> build("type", "t", "processContext", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'processContext' needs a process execution");
        assertThatThrownBy(() -> build("type", "t", "processContext", "maybe"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be true or false");
        // "false" is false, as variables often arrive as text
        assertThat(build("type", "t", "processContext", "false").getExtensionNames())
                .isEmpty();
    }

    @Test
    void unknownParametersAndBadEnumsFailBeforeAnythingIsSent() {
        CloudEventTargets targets = new CloudEventTargets(List.of(TARGET), null, DeliveryFailureHandler.logging());
        assertThatThrownBy(() -> EmitAction.execute(targets, params("type", "t", "typo", 1), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown parameter 'typo'")
                .hasMessageContaining("deliveryMode");
        assertThatThrownBy(() -> EmitAction.execute(targets, params("type", "t", "mode", "xml"), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'mode' must be one of [BINARY, STRUCTURED]");
        assertThatThrownBy(() -> EmitAction.execute(targets, params("type", "t", "deliveryMode", "later"), null))
                .hasMessageContaining("'deliveryMode' must be one of [AFTER_COMMIT, IMMEDIATE]");
    }

    @Test
    void afterCommitOutsideAnEngineCommandFailsLoudly() {
        CloudEventTargets targets = new CloudEventTargets(List.of(TARGET), null, DeliveryFailureHandler.logging());
        assertThatThrownBy(() -> EmitAction.execute(targets, params("type", "t"), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no engine command is active")
                .hasMessageContaining("IMMEDIATE");
    }

    @Test
    void aTargetsConstructorThatFailsClosesTheDispatcherItWasGiven() {
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher();

        assertThatThrownBy(() -> new CloudEventTargets(
                        List.of(TARGET, TARGET), null, DeliveryFailureHandler.logging(), dispatcher))
                .hasMessageContaining("defined twice");

        assertThatThrownBy(() -> dispatcher.submit(() -> {}))
                .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
    }

    @Test
    void targetsResolveNamesAndDefaults() {
        CloudEventTarget other =
                CloudEventTarget.builder("other").url("http://localhost:9/o").build();
        CloudEventTargets two = new CloudEventTargets(List.of(TARGET, other), null, DeliveryFailureHandler.logging());
        assertThatThrownBy(() -> two.get(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no default target");
        assertThat(two.get("other").target()).isSameAs(other);
        assertThat(new CloudEventTargets(List.of(TARGET), "", DeliveryFailureHandler.logging())
                        .get(null)
                        .target())
                .isSameAs(TARGET);
        assertThatThrownBy(() -> new CloudEventTargets(List.of(TARGET), "ghost", DeliveryFailureHandler.logging()))
                .hasMessageContaining("default CloudEvents target 'ghost' is not configured");
        assertThatThrownBy(() -> new CloudEventTargets(List.of(TARGET, TARGET), null, DeliveryFailureHandler.logging()))
                .hasMessageContaining("defined twice");
        assertThatThrownBy(() -> new CloudEventTargets(List.of(), null, DeliveryFailureHandler.logging()))
                .hasMessageContaining("at least one CloudEvents target");
    }
}
