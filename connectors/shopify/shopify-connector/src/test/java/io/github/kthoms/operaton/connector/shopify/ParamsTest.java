/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static io.github.kthoms.operaton.connector.shopify.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The typed parameter readers: wrong types and values fail loudly, messages name the parameter, never the value. */
class ParamsTest {

    private static Params of(Object... keysAndValues) {
        return new Params(params(keysAndValues), "shopify test");
    }

    @Test
    void credentialAndEndpointNamesAreRefusedCaseInsensitively() {
        for (String name : List.of("TOKEN", "accessToken", "webhookSecret", "apiVersion", "baseUrl", "url", "secret")) {
            assertThatThrownBy(() -> of(name, "value-1").rejectCredentials())
                    .hasMessageStartingWith("shopify test: parameter '" + name + "' is not accepted")
                    .hasMessageNotContaining("value-1");
        }
    }

    @Test
    void booleansAcceptBooleansAndTheirTextOnly() {
        assertThat(of("a", true).bool("a", false)).isTrue();
        assertThat(of("a", "FALSE").bool("a", true)).isFalse();
        assertThat(of().bool("a", true)).isTrue();
        assertThatThrownBy(() -> of("a", "yes").bool("a", false))
                .hasMessage("shopify test: parameter 'a' must be true or false");
    }

    @Test
    void integersAreWholeNumbersInsideTheirBounds() {
        assertThat(of("n", "-3").integer("n", 0, -10, 10)).isEqualTo(-3);
        assertThat(of("n", 10L).integer("n", 0, -10, 10)).isEqualTo(10);
        assertThat(of("n", 2.0d).integer("n", 0, -10, 10)).isEqualTo(2);
        assertThatThrownBy(() -> of("n", "1.5").integer("n", 0, -10, 10))
                .hasMessage("shopify test: parameter 'n' must be a whole number");
        assertThatThrownBy(() -> of("n", 11).integer("n", 0, -10, 10))
                .hasMessage("shopify test: parameter 'n' must be between -10 and 10");
    }

    @Test
    void textListsComeFromListsJsonArraysOrCommaSeparatedText() {
        assertThat(of("t", "a, b,,c").strings("t")).containsExactly("a", "b", "c");
        assertThat(of("t", "[\"a,b\",\"c\"]").strings("t")).containsExactly("a,b", "c");
        assertThat(of("t", List.of(" x ")).strings("t")).containsExactly("x");
        assertThatThrownBy(() -> of("t", Map.of()).strings("t"))
                .hasMessageStartingWith("shopify test: parameter 't' must be a list");
    }

    @Test
    void listsComeFromListsOrJsonArrayText() {
        assertThat(of("l", "[{\"id\":1}]").list("l")).containsExactly(Map.of("id", 1));
        assertThat(of("l", List.of(1, 2)).list("l")).containsExactly(1, 2);
        assertThat(of().list("l")).isNull();
        assertThatThrownBy(() -> of("l", "{}").list("l")).hasMessage("shopify test: parameter 'l' is not a JSON array");
    }

    @Test
    void bytesAreTakenExactlyAndNeverTrimmed() {
        assertThat(of("b", " {} ").requiredBytes("b")).isEqualTo(" {} ".getBytes(StandardCharsets.UTF_8));
        assertThat(of("b", new byte[] {1, 2}).requiredBytes("b")).containsExactly(1, 2);
        assertThatThrownBy(() -> of("b", "").requiredBytes("b")).hasMessage("shopify test: parameter 'b' is required");
        assertThatThrownBy(() -> of("b", 5).requiredBytes("b"))
                .hasMessage("shopify test: parameter 'b' must be text or a byte array, was Integer");
    }
}
