/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.docusign.DocusignException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The nesting cap of the JSON reader, exact to the level: the top-level value is depth 0, the cap is depth 64. */
class JsonTest {

    private static String nested(int containers) {
        return "[".repeat(containers) + "]".repeat(containers);
    }

    @Test
    void aValueAtDepthSixtyFourIsRead() {
        // 65 nested arrays: the innermost one is at depth 64
        Object value = Json.read(nested(65));
        int depth = 0;
        while (value instanceof List<?> list && !list.isEmpty()) {
            value = list.get(0);
            depth++;
        }
        assertThat(depth).isEqualTo(64);
    }

    @Test
    void aValueAtDepthSixtyFiveIsRefused() {
        assertThatThrownBy(() -> Json.read(nested(66)))
                .isInstanceOf(DocusignException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void objectsCountTowardsTheSameCap() {
        String atCap = "{\"a\":".repeat(64) + "1" + "}".repeat(64);
        assertThat(Json.read(atCap)).isNotNull();
        String overCap = "{\"a\":".repeat(65) + "1" + "}".repeat(65);
        assertThatThrownBy(() -> Json.read(overCap)).hasMessageContaining("nesting deeper than 64");
    }
}
