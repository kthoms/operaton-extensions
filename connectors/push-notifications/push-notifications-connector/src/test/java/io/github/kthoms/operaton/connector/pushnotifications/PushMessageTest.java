/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pushnotifications.internal.PushParams;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The bad-input round: every parameter the connector and the delegate read. */
class PushMessageTest {

    static PushMessage message(String body, List<String> tokens, Map<String, String> data) {
        return new PushMessage(null, null, "t", body, data, tokens, null);
    }

    @Test
    void aBodyAndATokenAreRequired() {
        assertThatThrownBy(() -> message(null, List.of("a"), Map.of())).hasMessageContaining("'body'");
        assertThatThrownBy(() -> message("  ", List.of("a"), Map.of())).hasMessageContaining("'body'");
        assertThatThrownBy(() -> message("b", null, Map.of())).hasMessageContaining("'tokens'");
        assertThatThrownBy(() -> message("b", List.of(), Map.of())).hasMessageContaining("'tokens'");
        assertThatThrownBy(() -> message("b", java.util.Arrays.asList("a", null), Map.of()))
                .hasMessageContaining("blank token");
        assertThatThrownBy(() -> message("b", List.of(" "), Map.of())).hasMessageContaining("blank token");
    }

    @Test
    void tokensAreTrimmedDeduplicatedAndBounded() {
        assertThat(message("b", List.of(" a ", "a", "b"), Map.of()).tokens()).containsExactly("a", "b");

        List<String> max = new ArrayList<>();
        for (int i = 0; i < PushMessage.MAX_TOKENS; i++) {
            max.add("t" + i);
        }
        assertThat(message("b", max, Map.of()).tokens()).hasSize(PushMessage.MAX_TOKENS);
        max.add("one-more");
        assertThatThrownBy(() -> message("b", max, Map.of())).hasMessageContaining("501 tokens");
    }

    @Test
    void aTokenWithWhitespaceOrControlCharactersOrTooLongIsRefused() {
        assertThatThrownBy(() -> message("b", List.of("a b"), Map.of())).hasMessageContaining("whitespace or control");
        assertThatThrownBy(() -> message("b", List.of("a\nb"), Map.of())).hasMessageContaining("whitespace or control");
        assertThatThrownBy(() -> message("b", List.of("a\u007fb"), Map.of()))
                .hasMessageContaining("whitespace or control");
        assertThat(message("b", List.of("x".repeat(PushMessage.MAX_TOKEN_LENGTH)), Map.of())
                        .tokens())
                .hasSize(1);
        assertThatThrownBy(() -> message("b", List.of("x".repeat(PushMessage.MAX_TOKEN_LENGTH + 1)), Map.of()))
                .hasMessageContaining("longer than 4096");
    }

    @Test
    void dataIsBoundedAndHasNoNullValues() {
        Map<String, String> nullValue = new HashMap<>();
        nullValue.put("k", null);
        assertThatThrownBy(() -> message("b", List.of("a"), nullValue)).hasMessageContaining("'k' has no value");
        Map<String, String> blankKey = new HashMap<>();
        blankKey.put(" ", "v");
        assertThatThrownBy(() -> message("b", List.of("a"), blankKey)).hasMessageContaining("keys");

        Map<String, String> many = new LinkedHashMap<>();
        for (int i = 0; i < PushMessage.MAX_DATA_ENTRIES; i++) {
            many.put("k" + i, "v");
        }
        assertThat(message("b", List.of("a"), many).data()).hasSize(100);
        many.put("one-more", "v");
        assertThatThrownBy(() -> message("b", List.of("a"), many)).hasMessageContaining("101 entries");
    }

    @Test
    void theCollapseKeyIsOptionalAndBoundedToAPNsLimits() {
        assertThat(new PushMessage(null, null, null, "b", null, List.of("a"), null).collapseKey())
                .isNull();
        assertThat(new PushMessage(null, null, null, "b", null, List.of("a"), "order-4711").collapseKey())
                .isEqualTo("order-4711");
        assertThat(new PushMessage(null, null, null, "b", null, List.of("a"), "k".repeat(64)).collapseKey())
                .hasSize(64);
        for (String bad : List.of("", " ", "has space", "k".repeat(65), "tab\there", "caf\u00e9", "line\nbreak")) {
            assertThatThrownBy(() -> new PushMessage(null, null, null, "b", null, List.of("a"), bad))
                    .as(bad)
                    .hasMessageContaining("'collapseKey' must be 1 to 64");
        }
    }

    @Test
    void theMessageIsImmutable() {
        List<String> tokens = new ArrayList<>(List.of("a"));
        Map<String, String> data = new HashMap<>(Map.of("k", "v"));
        PushMessage message = message("b", tokens, data);
        tokens.add("b");
        data.put("x", "y");

        assertThat(message.tokens()).containsExactly("a");
        assertThat(message.data()).containsOnlyKeys("k");
        assertThatThrownBy(() -> message.tokens().add("c")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void parametersRejectUnknownNamesAndWrongTypes() {
        assertThatThrownBy(() -> PushParams.message(Map.of("body", "b", "tokens", "a", "priority", "high")))
                .hasMessageContaining("Unknown push parameter(s) [priority]");
        assertThatThrownBy(() -> PushParams.message(Map.of("body", 5, "tokens", "a")))
                .hasMessageContaining("'body' must be a string");
        assertThatThrownBy(() -> PushParams.message(Map.of("body", "b", "tokens", 5)))
                .hasMessageContaining("string or a list of strings");
        assertThatThrownBy(() -> PushParams.message(Map.of("body", "b", "tokens", List.of(1))))
                .hasMessageContaining("strings only, found Integer");
        assertThatThrownBy(() -> PushParams.message(Map.of("body", "b", "tokens", "a", "data", "x")))
                .hasMessageContaining("'data' must be a map");
        assertThatThrownBy(() -> PushParams.message(Map.of("body", "b", "tokens", "a", "data", Map.of("k", List.of()))))
                .hasMessageContaining("data entry 'k'");
        assertThatThrownBy(() -> PushParams.message(Map.of("body", "b", "tokens", "a", "data", Map.of(1, "v"))))
                .hasMessageContaining("keys of the push parameter 'data'");
    }

    @Test
    void parametersAcceptListsArraysSingleTokensAndScalarData() {
        PushMessage list = PushParams.message(
                Map.of("body", "b", "tokens", List.of("a", "b"), "data", Map.of("n", 5, "f", true, "s", "x")));
        assertThat(list.tokens()).containsExactly("a", "b");
        assertThat(list.data())
                .containsEntry("n", "5")
                .containsEntry("f", "true")
                .containsEntry("s", "x");
        assertThat(PushParams.message(Map.of("body", "b", "tokens", new Object[] {"a"}))
                        .tokens())
                .containsExactly("a");
        assertThat(PushParams.message(Map.of("body", "b", "tokens", "a")).tokens())
                .containsExactly("a");
    }
}
