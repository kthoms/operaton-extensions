/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ValueSourceTest {

    private static final String JSON =
            "{\"id\":\"evt_1\",\"n\":42,\"big\":12345678901234567890,\"f\":1.5,\"ok\":true,\"nil\":null,"
                    + "\"a.b\":\"dotted\",\"o\":{\"x\":[{\"y\":\"deep\"}]}}";

    private static ParsedRequest json() {
        WebhookRequest r = WebhookRequest.builder("push")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("X-GitHub-Event", "push")
                .queryParameter("tenant", "acme")
                .body(JSON)
                .build();
        return ParsedRequest.parse(r, BodyFormat.AUTO, true, Instant.ofEpochMilli(1234));
    }

    private static Object get(String expression) {
        return ValueSource.parse(expression).extract(json());
    }

    @Test
    void jsonPaths() {
        assertThat(get("$.id")).isEqualTo("evt_1");
        assertThat(get("$.n")).isEqualTo(42L);
        assertThat(get("$.big")).isEqualTo("12345678901234567890");
        assertThat(get("$.f")).isEqualTo(1.5);
        assertThat(get("$.ok")).isEqualTo(true);
        assertThat(get("$['a.b']")).isEqualTo("dotted");
        assertThat(get("$.o.x[0].y")).isEqualTo("deep");
        assertThat(get("$.o.x")).isEqualTo("[{\"y\":\"deep\"}]");
        assertThat((String) get("$")).startsWith("{\"id\":\"evt_1\"");
    }

    @Test
    void httpParts() {
        assertThat(get("header:x-github-event")).isEqualTo("push");
        assertThat(get("query:tenant")).isEqualTo("acme");
        assertThat(get("method")).isEqualTo("POST");
        assertThat(get("route")).isEqualTo("push");
        assertThat(get("received")).isEqualTo(1234L);
        assertThat((String) get("body")).isEqualTo(JSON);
        assertThat(get("const:a?b")).isEqualTo("a?b");
    }

    @Test
    void requiredAbsentIs422AndOptionalIsNull() {
        assertThatThrownBy(() -> get("$.missing"))
                .isInstanceOfSatisfying(
                        RequestRejectedException.class,
                        e -> assertThat(e.status()).isEqualTo(422));
        assertThatThrownBy(() -> get("$.nil")).isInstanceOf(RequestRejectedException.class);
        assertThatThrownBy(() -> get("header:nope")).isInstanceOf(RequestRejectedException.class);
        assertThat(get("$.missing?")).isNull();
        assertThat(get("$.nil?")).isNull();
        assertThat(get("header:nope?")).isNull();
        assertThat(get("$.o.x[5].y?")).isNull();
    }

    @Test
    void malformedExpressionsAreRejected() {
        for (String bad : new String[] {"", "foo", "header:", "query:", "$.", "$[x]", "$[0", "$a"}) {
            assertThatThrownBy(() -> ValueSource.parse(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void formBodyIsAFlatObject() {
        WebhookRequest r = WebhookRequest.builder("f")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .body("name=Jane+Doe&tag=a&tag=b&e=%C3%A4")
                .build();
        ParsedRequest p = ParsedRequest.parse(r, BodyFormat.AUTO, true, Instant.now());
        assertThat(ValueSource.parse("$.name").extract(p)).isEqualTo("Jane Doe");
        assertThat(ValueSource.parse("$.tag[1]").extract(p)).isEqualTo("b");
        assertThat(ValueSource.parse("$.e").extract(p)).isEqualTo("ä");
    }

    @Test
    void contentTypeHandling() {
        WebhookRequest text = WebhookRequest.builder("t")
                .header("Content-Type", "text/plain")
                .body("hi")
                .build();
        assertThatThrownBy(() -> ParsedRequest.parse(text, BodyFormat.AUTO, true, Instant.now()))
                .isInstanceOfSatisfying(
                        RequestRejectedException.class,
                        e -> assertThat(e.status()).isEqualTo(415));
        assertThat(ValueSource.parse("body").extract(ParsedRequest.parse(text, BodyFormat.AUTO, false, Instant.now())))
                .isEqualTo("hi");
        WebhookRequest bad = WebhookRequest.builder("t")
                .header("Content-Type", "application/json")
                .body("{oops")
                .build();
        assertThatThrownBy(() -> ParsedRequest.parse(bad, BodyFormat.AUTO, false, Instant.now()))
                .isInstanceOfSatisfying(
                        RequestRejectedException.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_json"));
        assertParserWouldQuote("{\"secret\": hunter2}");
        WebhookRequest secret = WebhookRequest.builder("t")
                .header("Content-Type", "application/json")
                .body("{\"secret\": hunter2}")
                .build();
        assertThatThrownBy(() -> ParsedRequest.parse(secret, BodyFormat.AUTO, false, Instant.now()))
                .isInstanceOfSatisfying(RequestRejectedException.class, e -> {
                    assertThat(e.getMessage())
                            .isEqualTo("the body is not valid JSON: JsonParseException at line 1, column 12");
                    assertThat(e.getCause()).isNull();
                });
        WebhookRequest forced = WebhookRequest.builder("t")
                .header("Content-Type", "text/plain")
                .body("{\"a\":1}")
                .build();
        assertThat(ValueSource.parse("$.a").extract(ParsedRequest.parse(forced, BodyFormat.JSON, true, Instant.now())))
                .isEqualTo(1L);
        WebhookRequest badForm = WebhookRequest.builder("t").body("a=%zz").build();
        assertThatThrownBy(() -> ParsedRequest.parse(badForm, BodyFormat.FORM, true, Instant.now()))
                .isInstanceOfSatisfying(
                        RequestRejectedException.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_form"));
    }

    /** Proves the test can fail: Jackson itself quotes the unquoted token in its message. */
    private static void assertParserWouldQuote(String body) {
        try {
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            throw new AssertionError("expected invalid JSON: " + body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            assertThat(e.getOriginalMessage()).contains("hunter2");
        }
    }
}
