/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gitlab.GitlabException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The hand-written JSON reader: bounded nesting (a deep answer fails with the connector's exception) and exact numbers. */
class JsonTest {

    private static String nested(int levels) {
        return "[".repeat(levels) + "]".repeat(levels);
    }

    @Test
    void nestingUpToTheLimitIsReadAndOneLevelMoreFailsWithTheConnectorsException() {
        assertThat(Json.read(nested(65))).isInstanceOf(List.class);
        assertThatThrownBy(() -> Json.read(nested(66)))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("nesting deeper than 64");
        assertThatThrownBy(() -> Json.read(nested(100_000))).isInstanceOf(GitlabException.class);
    }

    @Test
    void wholeNumbersAreLongAndFractionsDouble() {
        Map<String, Object> json = Json.readObject("{\"iid\":42,\"big\":9007199254740993,\"ratio\":1.5}");
        assertThat(json)
                .containsEntry("iid", 42L)
                .containsEntry("big", 9007199254740993L)
                .containsEntry("ratio", 1.5);
    }

    @Test
    void invalidJsonFailsLoudly() {
        assertThatThrownBy(() -> Json.read("{\"a\":")).isInstanceOf(GitlabException.class);
        assertThatThrownBy(() -> Json.read("{} x")).hasMessageContaining("unexpected content");
        assertThatThrownBy(() -> Json.readObject("[]")).hasMessageContaining("Expected a JSON object");
    }

    @Test
    void theWriterKeepsOrderAndEscapes() {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("b", "quote\" and\nnewline");
        map.put("a", List.of(1, true));
        assertThat(Json.write(map)).isEqualTo("{\"b\":\"quote\\\" and\\nnewline\",\"a\":[1,true]}");
    }
}
