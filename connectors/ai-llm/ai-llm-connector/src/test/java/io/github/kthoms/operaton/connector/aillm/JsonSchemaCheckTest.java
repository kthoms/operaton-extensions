/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.aillm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.aillm.internal.JsonSchemaCheck;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonSchemaCheckTest {

    final JsonSchemaCheck check = JsonSchemaCheck.compile(
            "{\"type\":\"object\",\"required\":[\"n\"],\"properties\":{\"n\":{\"type\":\"integer\",\"minimum\":1}}}");

    @Test
    void acceptsAValidDocumentAlsoInACodeFence() {
        assertThat(check.check("{\"n\": 2}").value()).isEqualTo(Map.of("n", 2));
        assertThat(check.check("```json\n{\"n\":3}\n```").json()).isEqualTo("{\"n\":3}");
    }

    @Test
    void jsonErrorsNameLineAndColumnButNeverTheText() {
        String bad = "{\"secret\": hunter2}";
        assertParserWouldQuote(bad);
        // the problems are sent back to the model and end up in incidents and logs
        assertThat(check.check(bad).problems())
                .containsExactly("the answer is not valid JSON: JsonParseException at line 1, column 12");
        assertThatThrownBy(() -> JsonSchemaCheck.compile(bad))
                .isInstanceOf(AiLlmException.class)
                .hasNoCause()
                .hasMessage("jsonSchema is not valid JSON: JsonParseException at line 1, column 12");
        for (var tool : List.of(
                new io.github.kthoms.operaton.connector.aillm.tool.ProcessVariableTool(List.of("a")),
                io.github.kthoms.operaton.connector.aillm.tool.BeanMethodTool.of("t", "d", new Object(), "toString"))) {
            assertThatThrownBy(() -> tool.execute(bad, null))
                    .isInstanceOf(io.github.kthoms.operaton.connector.aillm.tool.ToolRefusedException.class)
                    .hasNoCause()
                    .hasMessage("The arguments are not a JSON object: JsonParseException at line 1, column 12");
        }
    }

    @Test
    void reportsWhatIsWrong() {
        assertThat(check.check("").problems()).containsExactly("the answer was empty");
        assertThat(check.check("hunter2=2").problems().get(0))
                .startsWith("the answer is not valid JSON")
                .doesNotContain("hunter2");
        List<String> problems = check.check("{\"n\":0}").problems();
        assertThat(problems).hasSize(1);
        assertThat(problems.get(0)).contains("minimum").contains("/n");
        assertThat(check.check("{}").problems().get(0)).contains("required");
    }

    @Test
    void honoursTheDeclaredDraft() {
        JsonSchemaCheck draft7 = JsonSchemaCheck.compile(
                "{\"$schema\":\"http://json-schema.org/draft-07/schema#\",\"type\":\"array\",\"items\":{\"type\":\"string\"}}");
        assertThat(draft7.check("[\"a\"]").valid()).isTrue();
        assertThat(draft7.check("[1]").valid()).isFalse();
    }

    @Test
    void refusesRemoteReferencesAndNonObjects() {
        assertThatThrownBy(() -> JsonSchemaCheck.compile("{\"$ref\":\"https://example.org/s.json\"}"))
                .isInstanceOf(AiLlmException.class)
                .hasMessageContaining("https://example.org/s.json");
        assertThatThrownBy(() -> JsonSchemaCheck.compile("[1]")).hasMessageContaining("must be a JSON object");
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
