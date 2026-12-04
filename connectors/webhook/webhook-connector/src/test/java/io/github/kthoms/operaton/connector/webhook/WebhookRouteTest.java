/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webhook.auth.TokenVerifier;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WebhookRouteTest {

    private static WebhookRoute.Builder valid() {
        return WebhookRoute.builder("r1")
                .processDefinitionKey("p")
                .verifier(TokenVerifier.builder().token("t").build());
    }

    private static void invalid(WebhookRoute.Builder b, String fragment) {
        assertThatThrownBy(b::build)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fragment);
    }

    @Test
    void validationFailsLoudly() {
        invalid(WebhookRoute.builder("bad/id").processDefinitionKey("p").allowUnauthenticated(true), "URL segment");
        invalid(WebhookRoute.builder("r").allowUnauthenticated(true), "processDefinitionKey and/or messageName");
        invalid(WebhookRoute.builder("r").processDefinitionKey("p"), "no authentication configured");
        invalid(valid().allowUnauthenticated(true), "both unauthenticated");
        invalid(valid().correlationKey("x", "$.x"), "correlation keys need a messageName");
        invalid(valid().variable("v", "nonsense"), "variable 'v'");
        invalid(valid().businessKey("$."), "businessKey");
        invalid(valid().bodyFormat(BodyFormat.RAW).variable("v", "$.a"), "needs JSON");
        invalid(valid().maxBodySize(0), "maxBodySize");
        invalid(valid().idempotencyVariable("k"), "needs an idempotencyKey");
    }

    @Test
    void defaultVariableIsPayload() {
        WebhookRoute route = valid().build();
        ParsedRequest p = ParsedRequest.parse(
                WebhookRequest.builder("r1").body("hello").build(), BodyFormat.AUTO, false, Instant.now());
        assertThat(route.map(p).variables()).containsOnly(java.util.Map.entry("payload", "hello"));
    }

    @Test
    void mapsAllParts() {
        WebhookRoute route = WebhookRoute.builder("r1")
                .messageName("m")
                .allowUnauthenticated(true)
                .businessKey("$.sha")
                .correlationKey("order", "$.order")
                .variable("who", "header:X-User")
                .variable("opt", "$.nothing?")
                .idempotencyKey("header:X-Id")
                .idempotencyVariable("deliveryId")
                .build();
        WebhookRequest r = WebhookRequest.builder("r1")
                .header("Content-Type", "application/json")
                .header("X-User", "bob")
                .header("X-Id", "d-1")
                .body("{\"sha\":\"abc\",\"order\":7}")
                .build();
        MappedRequest m = route.map(ParsedRequest.parse(r, BodyFormat.AUTO, true, Instant.now()));
        assertThat(m.businessKey()).isEqualTo("abc");
        assertThat(m.correlationKeys()).containsEntry("order", 7L);
        assertThat(m.variables())
                .containsEntry("who", "bob")
                .containsEntry("deliveryId", "d-1")
                .doesNotContainKey("opt");
        assertThat(m.idempotencyKey()).isEqualTo("d-1");
        assertThat(route.correlates(m)).isTrue();
    }

    @Test
    void missingCorrelationKeyIs422() {
        WebhookRoute route = WebhookRoute.builder("r1")
                .messageName("m")
                .allowUnauthenticated(true)
                .correlationKey("order", "$.order?")
                .build();
        WebhookRequest r = WebhookRequest.builder("r1")
                .header("Content-Type", "application/json")
                .body("{}")
                .build();
        assertThatThrownBy(() -> route.map(ParsedRequest.parse(r, BodyFormat.AUTO, true, Instant.now())))
                .isInstanceOfSatisfying(
                        RequestRejectedException.class,
                        e -> assertThat(e.status()).isEqualTo(422));
    }
}
