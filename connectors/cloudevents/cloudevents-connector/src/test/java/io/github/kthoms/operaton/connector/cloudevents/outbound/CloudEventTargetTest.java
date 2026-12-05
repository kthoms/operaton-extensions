/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** A target that is not valid never goes live, and its secrets never show. */
class CloudEventTargetTest {

    private static CloudEventTarget.Builder valid() {
        return CloudEventTarget.builder("crm").url("https://crm.example.com/events");
    }

    @Test
    void defaultsAreExplicitTimeoutsAndBinaryMode() {
        CloudEventTarget target = valid().build();

        assertThat(target.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(target.requestTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(target.maxAttempts()).isEqualTo(3);
        assertThat(target.defaultMode()).isEqualTo(EncodingMode.BINARY);
        assertThat(target.bearerToken()).isNull();
    }

    @Test
    void theUrlMustBeAbsoluteHttpWithoutCredentials() {
        assertThatThrownBy(() -> CloudEventTarget.builder("x").build()).hasMessageContaining("url is required");
        assertThatThrownBy(() -> CloudEventTarget.builder("x").url("/relative").build())
                .hasMessageContaining("absolute and use http or https");
        assertThatThrownBy(
                        () -> CloudEventTarget.builder("x").url("ftp://host/x").build())
                .hasMessageContaining("absolute and use http or https");
        assertThatThrownBy(() -> CloudEventTarget.builder("x")
                        .url("https://user:pw@host/x")
                        .build())
                .hasMessageContaining("credentials do not belong in the url")
                .hasMessageNotContaining("pw");
        assertThatThrownBy(() ->
                        CloudEventTarget.builder("bad name").url("https://h/x").build())
                .hasMessageContaining("invalid target name");
    }

    @Test
    void credentialsNeverTravelInClearTextToAnotherHost() {
        assertThatThrownBy(() -> CloudEventTarget.builder("x")
                        .url("http://crm.example.com/events")
                        .bearerToken("secret")
                        .build())
                .hasMessageContaining("clear text")
                .hasMessageNotContaining("secret");
        assertThatThrownBy(() -> CloudEventTarget.builder("x")
                        .url("http://crm.example.com/events")
                        .header("Authorization", "Basic abc")
                        .build())
                .hasMessageContaining("clear text");
        // loopback is fine, so is an explicit opt-in, and so is no credential at all
        CloudEventTarget.builder("x")
                .url("http://localhost:8080/e")
                .bearerToken("t")
                .build();
        CloudEventTarget.builder("x")
                .url("http://127.0.0.1:8080/e")
                .bearerToken("t")
                .build();
        CloudEventTarget.builder("x")
                .url("http://[::1]:8080/e")
                .bearerToken("t")
                .build();
        CloudEventTarget.builder("x")
                .url("http://crm.example.com/e")
                .bearerToken("t")
                .allowInsecureHttp(true)
                .build();
        CloudEventTarget.builder("x").url("http://crm.example.com/e").build();
        // a look-alike name is not loopback
        assertThatThrownBy(() -> CloudEventTarget.builder("x")
                        .url("http://localhost.evil.example/e")
                        .bearerToken("t")
                        .build())
                .hasMessageContaining("clear text");
    }

    @Test
    void hexOnlyHostNamesAreNamesNotAddressLiteralsAndAreNeverResolved() {
        // "cafe" and "dead" are made of hex digits only: they are host names, not IPv6 literals, and no lookup is made
        for (String host : new String[] {"cafe", "dead", "beef", "ab", "01.1.1.1"}) {
            assertThatThrownBy(() -> CloudEventTarget.builder("x")
                            .url("http://" + host + "/e")
                            .bearerToken("t")
                            .build())
                    .as(host)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("clear text")
                    .hasMessageNotContaining("address literal");
            // without credentials they are fine like any other name
            CloudEventTarget.builder("x").url("http://" + host + "/e").build();
        }
    }

    @Test
    void headersCannotCollideWithTheBinding() {
        assertThatThrownBy(() -> valid().header("ce-type", "x").build())
                .hasMessageContaining("written by the CloudEvents binding");
        assertThatThrownBy(() -> valid().header("Content-Type", "x").build())
                .hasMessageContaining("written by the CloudEvents binding");
        assertThatThrownBy(() -> valid().header("X-Ok", "line\nbreak").build()).hasMessageContaining("line break");
        assertThatThrownBy(() -> valid().header("bad header", "x").build())
                .hasMessageContaining("not a valid header name");
        assertThatThrownBy(() -> valid().bearerToken("t")
                        .header("authorization", "Basic x")
                        .build())
                .hasMessageContaining("either bearerToken or an Authorization header");
        assertThatThrownBy(() -> valid().bearerToken("t\nx").build()).hasMessageContaining("line break");
    }

    @Test
    void limitsAreValidated() {
        assertThatThrownBy(() -> valid().maxAttempts(0).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> valid().maxAttempts(11).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> valid().connectTimeout(Duration.ZERO).build()).hasMessageContaining("connectTimeout");
        assertThatThrownBy(() -> valid().requestTimeout(Duration.ofSeconds(-1)).build())
                .hasMessageContaining("requestTimeout");
        assertThatThrownBy(() -> valid().backoffMultiplier(0.5).build()).hasMessageContaining("backoffMultiplier");
        assertThatThrownBy(() -> valid().defaultSource("http://bad host").build())
                .hasMessageContaining("defaultSource");
    }

    @Test
    void timeoutsAndBackoffsAreCappedLikeTheAttemptsBecauseASendHoldsItsThread() {
        Duration limit = CloudEventTarget.MAX_DURATION;
        CloudEventTarget atLimit = valid().connectTimeout(limit)
                .requestTimeout(limit)
                .initialBackoff(limit)
                .maxBackoff(limit)
                .maxAttempts(10)
                .build();
        assertThat(atLimit.requestTimeout()).isEqualTo(limit);
        Duration over = limit.plusMillis(1);
        assertThatThrownBy(() -> valid().requestTimeout(over).build())
                .hasMessageContaining("requestTimeout must be at most");
        assertThatThrownBy(() -> valid().connectTimeout(over).build())
                .hasMessageContaining("connectTimeout must be at most");
        assertThatThrownBy(() -> valid().maxBackoff(Duration.ofHours(1)).build())
                .hasMessageContaining("maxBackoff must be at most");
        assertThatThrownBy(() -> valid().initialBackoff(over).build())
                .hasMessageContaining("initialBackoff must be at most");
    }

    @Test
    void secretsDoNotAppearInTheStringForm() {
        CloudEventTarget target =
                valid().bearerToken("top-secret").header("X-Key", "also-secret").build();

        assertThat(target.toString()).doesNotContain("top-secret").doesNotContain("also-secret");
        assertThat(target.toString()).contains("crm").contains("crm.example.com");
    }
}
