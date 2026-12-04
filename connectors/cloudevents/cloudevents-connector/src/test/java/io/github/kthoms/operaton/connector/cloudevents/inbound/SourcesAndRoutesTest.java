/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.cloudevents.core.builder.CloudEventBuilder;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

/** Patterns, source expressions and route validation: every table row of the README is asserted here. */
class SourcesAndRoutesTest {

    private static ReceivedEvent event(String json) {
        CloudEventBuilder builder = CloudEventBuilder.v1()
                .withId("e1")
                .withType("com.acme.order.placed")
                .withSource(URI.create("/orders"))
                .withSubject("order/1")
                .withTime(OffsetDateTime.parse("2026-03-01T10:00:00Z"))
                .withDataSchema(URI.create("https://schemas.example/order"))
                .withExtension("tier", "gold")
                .withExtension("level", 5)
                .withExtension("vip", true);
        if (json != null) {
            builder.withData("application/json", json.getBytes(StandardCharsets.UTF_8));
        }
        return new ReceivedEvent(builder.build());
    }

    @Test
    void patternsAreExactOrGlobs() {
        assertThat(EventPattern.parse("com.acme.order.placed").matches("com.acme.order.placed"))
                .isTrue();
        assertThat(EventPattern.parse("com.acme.order.placed").matches("com.acme.order.placed2"))
                .isFalse();
        assertThat(EventPattern.parse("com.acme.order.*").matches("com.acme.order.placed"))
                .isTrue();
        assertThat(EventPattern.parse("com.acme.order.*").matches("com.acme.order.a.b"))
                .isTrue();
        assertThat(EventPattern.parse("com.acme.order.*").matches("com.acme.orders"))
                .isFalse();
        assertThat(EventPattern.parse("*.placed").matches("a.b.placed")).isTrue();
        assertThat(EventPattern.parse("a*c*e").matches("abcde")).isTrue();
        assertThat(EventPattern.parse("*").matches("")).isTrue();
        // regex characters are literal
        assertThat(EventPattern.parse("a.b").matches("axb")).isFalse();
        assertThat(EventPattern.parse("a(b)+").matches("a(b)+")).isTrue();
        assertThat(EventPattern.parse("x").matches(null)).isFalse();
        assertThatThrownBy(() -> EventPattern.parse(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contextAttributesAreSources() {
        ReceivedEvent e = event(null);
        assertThat(ValueSource.parse("id").extract(e)).isEqualTo("e1");
        assertThat(ValueSource.parse("type").extract(e)).isEqualTo("com.acme.order.placed");
        assertThat(ValueSource.parse("source").extract(e)).isEqualTo("/orders");
        assertThat(ValueSource.parse("subject").extract(e)).isEqualTo("order/1");
        assertThat(ValueSource.parse("time").extract(e)).isEqualTo("2026-03-01T10:00Z");
        assertThat(ValueSource.parse("dataschema").extract(e)).isEqualTo("https://schemas.example/order");
        assertThat(ValueSource.parse("specversion").extract(e)).isEqualTo("1.0");
        assertThat(ValueSource.parse("datacontenttype?").extract(e)).isNull();
        assertThat(ValueSource.parse("data?").extract(e)).isNull();
        assertThat(ValueSource.parse("const:a b").extract(e)).isEqualTo("a b");
    }

    @Test
    void extensionsKeepTheirKind() {
        ReceivedEvent e = event(null);
        assertThat(ValueSource.parse("ext:tier").extract(e)).isEqualTo("gold");
        assertThat(ValueSource.parse("ext:level").extract(e)).isEqualTo(5L);
        assertThat(ValueSource.parse("ext:vip").extract(e)).isEqualTo(true);
        assertThat(ValueSource.parse("ext:none?").extract(e)).isNull();
        assertThatThrownBy(() -> ValueSource.parse("ext:none").extract(e))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("ext:none");
    }

    @Test
    void jsonPathsReadScalarsAndStructures() {
        ReceivedEvent e =
                event("{\"s\":\"text\",\"n\":12,\"d\":1.5,\"b\":false,\"big\":12345678901234567890,\"o\":{\"x\":1},"
                        + "\"a\":[10,{\"k\":\"v\"}],\"dotted.key\":\"y\",\"nul\":null}");
        assertThat(ValueSource.parse("data").extract(e)).asString().startsWith("{\"s\":\"text\"");
        assertThat(ValueSource.parse("$.s").extract(e)).isEqualTo("text");
        assertThat(ValueSource.parse("$.n").extract(e)).isEqualTo(12L);
        assertThat(ValueSource.parse("$.d").extract(e)).isEqualTo(1.5);
        assertThat(ValueSource.parse("$.b").extract(e)).isEqualTo(false);
        assertThat(ValueSource.parse("$.big").extract(e)).isEqualTo("12345678901234567890");
        assertThat(ValueSource.parse("$.o").extract(e)).isEqualTo("{\"x\":1}");
        assertThat(ValueSource.parse("$.a[0]").extract(e)).isEqualTo(10L);
        assertThat(ValueSource.parse("$.a[1].k").extract(e)).isEqualTo("v");
        assertThat(ValueSource.parse("$['dotted.key']").extract(e)).isEqualTo("y");
        assertThat(ValueSource.parse("$.nul?").extract(e)).isNull();
        assertThat(ValueSource.parse("$.missing.deep?").extract(e)).isNull();
        assertThat(ValueSource.parse("$.a[5]?").extract(e)).isNull();
        assertThat(ValueSource.parse("$").extract(e)).asString().contains("\"s\":\"text\"");
        assertThatThrownBy(() -> ValueSource.parse("$.missing").extract(e))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("$.missing");
    }

    @Test
    void anOptionalJsonSourceIsAbsentWhenThereIsNoJsonToReadItFrom() {
        // no data at all, and data that is not JSON: an optional value is absent, not a 422
        assertThat(ValueSource.parse("$.note?").extract(event(null))).isNull();
        assertThat(ValueSource.parse("$?").extract(event(null))).isNull();
        ReceivedEvent text = new ReceivedEvent(CloudEventBuilder.v1()
                .withId("t")
                .withType("t")
                .withSource(URI.create("/s"))
                .withData("text/plain", "x".getBytes(StandardCharsets.UTF_8))
                .build());
        assertThat(ValueSource.parse("$.note?").extract(text)).isNull();
        // the required form still refuses, and so does malformed JSON even when optional
        assertThatThrownBy(() -> ValueSource.parse("$.note").extract(event(null)))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("no data");
        assertThatThrownBy(() -> ValueSource.parse("$.note?").extract(event("{broken")))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("not valid JSON");
    }

    @Test
    void jsonSourcesNeedJsonData() {
        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(event(null)))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("no data");
        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(event("{broken")))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("not valid JSON");
        ReceivedEvent text = new ReceivedEvent(CloudEventBuilder.v1()
                .withId("t")
                .withType("t")
                .withSource(URI.create("/s"))
                .withData("text/plain", "x".getBytes(StandardCharsets.UTF_8))
                .build());
        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(text))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageContaining("text/plain");
        assertThat(ValueSource.parse("data").extract(text)).isEqualTo("x");
    }

    @Test
    void malformedSourcesAreRefusedWhenParsed() {
        for (String bad : new String[] {"", "bogus", "ext:", "$.", "$.a[", "$.a[x]", "$x", "headers"}) {
            assertThatThrownBy(() -> ValueSource.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void routeMatchingUsesTypeAndSubject() {
        CloudEventRoute route = CloudEventRoute.builder("r")
                .type("com.acme.order.*")
                .subject("order/*")
                .processDefinitionKey("p")
                .build();
        assertThat(route.matches("com.acme.order.placed", "order/1")).isTrue();
        assertThat(route.matches("com.acme.order.placed", "invoice/1")).isFalse();
        assertThat(route.matches("com.acme.order.placed", null)).isFalse();
        assertThat(route.matches("com.acme.invoice.sent", "order/1")).isFalse();
        CloudEventRoute any = CloudEventRoute.builder("r2")
                .type("com.acme.order.placed")
                .processDefinitionKey("p")
                .build();
        assertThat(any.matches("com.acme.order.placed", null)).isTrue();
        assertThat(any.matches("com.acme.order.placed", "whatever")).isTrue();
    }

    @Test
    void invalidRoutesNeverGoLive() {
        assertThatThrownBy(() ->
                        CloudEventRoute.builder("r").processDefinitionKey("p").build())
                .hasMessageContaining("type is required");
        assertThatThrownBy(() -> CloudEventRoute.builder("r").type("t").build())
                .hasMessageContaining("exactly one of processDefinitionKey and messageName");
        assertThatThrownBy(() -> CloudEventRoute.builder("r")
                        .type("t")
                        .processDefinitionKey("p")
                        .messageName("m")
                        .build())
                .hasMessageContaining("exactly one of processDefinitionKey and messageName");
        assertThatThrownBy(() -> CloudEventRoute.builder("r")
                        .type("t")
                        .processDefinitionKey("p")
                        .correlationKey("k", "id")
                        .build())
                .hasMessageContaining("correlation keys need a messageName");
        assertThatThrownBy(() -> CloudEventRoute.builder("bad id")
                        .type("t")
                        .processDefinitionKey("p")
                        .build())
                .hasMessageContaining("the id must be");
        assertThatThrownBy(() -> CloudEventRoute.builder("r")
                        .type("t")
                        .processDefinitionKey("p")
                        .businessKey("nonsense")
                        .build())
                .hasMessageContaining("businessKey")
                .hasMessageContaining("nonsense");
        assertThatThrownBy(() -> CloudEventRoute.builder("r")
                        .type("t")
                        .processDefinitionKey("p")
                        .variable("v", "$.")
                        .build())
                .hasMessageContaining("variable 'v'");
    }

    @Test
    void routeSemanticsAreDerivedFromTheConfiguration() {
        assertThat(CloudEventRoute.builder("a")
                        .type("t")
                        .processDefinitionKey("p")
                        .build()
                        .correlates())
                .isFalse();
        assertThat(CloudEventRoute.builder("b")
                        .type("t")
                        .messageName("m")
                        .build()
                        .correlates())
                .isFalse();
        assertThat(CloudEventRoute.builder("c")
                        .type("t")
                        .messageName("m")
                        .businessKey("subject")
                        .build()
                        .correlates())
                .isTrue();
        assertThat(CloudEventRoute.builder("d")
                        .type("t")
                        .messageName("m")
                        .correlationKey("orderId", "$.id")
                        .build()
                        .correlates())
                .isTrue();
    }
}
