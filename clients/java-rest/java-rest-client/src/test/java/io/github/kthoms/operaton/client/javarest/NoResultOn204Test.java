/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.JobApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An operation that can answer 204 next to a typed result returns null then. The operations are derived from the OpenAPI document,
 * and every generated return documentation of each of them must say so: a reader of the type alone would not know.
 */
class NoResultOn204Test {

    private static final Path DOCUMENT = Path.of("target/openapi/openapi.json");
    private static final Path API_SOURCES =
            Path.of("target/generated-sources/openapi/src/main/java/io/github/kthoms/operaton/client/javarest/api");
    private static final String MARKER = "if the engine answers 204 (no content)";
    private static final Pattern JAVADOC_AND_METHOD = Pattern.compile(
            "/\\*\\*((?:(?!\\*/).)*?)\\*/\\s*(?:@\\w+(?:\\([^)]*\\))?\\s*)*public [^\\n(]*? (\\w+)\\(", Pattern.DOTALL);

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    /** The operations with a 204 next to another 2xx, and those with a text answer (the engine answers 204 for no content). */
    private static TreeSet<String> operationsThatCanHaveNoResult() throws IOException {
        JsonNode document = new ObjectMapper().readTree(DOCUMENT.toFile());
        TreeSet<String> result = new TreeSet<>();
        document.get("paths")
                .fields()
                .forEachRemaining(path -> path.getValue().fields().forEachRemaining(method -> {
                    JsonNode operation = method.getValue();
                    if (!operation.has("responses")) {
                        return;
                    }
                    JsonNode responses = operation.get("responses");
                    boolean twoXx = false;
                    boolean has204 = responses.has("204");
                    boolean text = false;
                    for (var response = responses.fields(); response.hasNext(); ) {
                        var entry = response.next();
                        if (entry.getKey().startsWith("2")) {
                            twoXx |= !entry.getKey().equals("204");
                            JsonNode plain = entry.getValue().path("content").path("text/plain");
                            text |= plain.path("schema").path("type").asText().equals("string")
                                    && !plain.path("schema").has("format");
                        }
                    }
                    if ((has204 && twoXx) || text) {
                        result.add(operation.get("operationId").asText());
                    }
                }));
        return result;
    }

    @Test
    void everyOperationThatCanHaveNoResultSaysSoInEveryReturnDocumentationAndNoOtherOperationDoes() throws Exception {
        TreeSet<String> expected = operationsThatCanHaveNoResult();
        assertThat(expected)
                .as("operations of the document that can answer 204 with a typed result")
                .hasSize(18);

        Map<String, Integer> documented = new TreeMap<>();
        Map<String, Integer> all = new TreeMap<>();
        try (Stream<Path> files = Files.list(API_SOURCES)) {
            for (Path file :
                    files.filter(f -> f.toString().endsWith("Api.java")).toList()) {
                Matcher m = JAVADOC_AND_METHOD.matcher(Files.readString(file));
                while (m.find()) {
                    String name = m.group(2).replaceAll("WithHttpInfo$", "");
                    String returns = m.group(1)
                            .lines()
                            .filter(l -> l.contains("@return"))
                            .findFirst()
                            .orElse("");
                    if (returns.isEmpty()) {
                        continue;
                    }
                    all.merge(name, 1, Integer::sum);
                    if (returns.contains(MARKER)) {
                        documented.merge(name, 1, Integer::sum);
                    }
                }
            }
        }
        // four forms of each operation: with a request object and with parameters, each also with an ApiResponse
        for (String operation : expected) {
            assertThat(documented.get(operation))
                    .as("documented forms of " + operation + " of " + all.get(operation))
                    .isEqualTo(all.get(operation))
                    .isGreaterThanOrEqualTo(2);
        }
        assertThat(documented.keySet()).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void aNoContentAnswerIsNullForAFileAForATextAndForAJsonResult() throws Exception {
        stub.answering(StubServer.Response.noContent());
        ApiClient client = stub.apiClient();

        assertThat(new ProcessDefinitionApi(client).getProcessDefinitionDiagram("d1"))
                .isNull();
        assertThat(new JobApi(client).getStacktrace("j1")).isNull();
        assertThat(new TaskApi(client).complete("t1", null)).isNull();
    }
}
