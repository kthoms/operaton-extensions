/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.a2a.internal.Json;
import org.junit.jupiter.api.Test;

class JsonErrorTest {

    @Test
    void jsonErrorsNameLineAndColumnButNeverThePayload() {
        String bad = "{\"secret\": hunter2}";
        assertParserWouldQuote(bad);
        assertThatThrownBy(() -> Json.parse(bad, "the answer"))
                .isInstanceOf(A2aException.class)
                .hasNoCause()
                .hasMessage("the answer is not valid JSON: JsonParseException at line 1, column 12")
                .message()
                .doesNotContain("hunter2");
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
