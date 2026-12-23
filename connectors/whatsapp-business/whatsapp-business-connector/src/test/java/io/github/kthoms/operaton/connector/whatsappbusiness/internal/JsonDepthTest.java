/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import org.junit.jupiter.api.Test;

/** The nesting limit of the JSON reader (64 levels below the root document) at its boundary. */
class JsonDepthTest {

    /** The empty array wrapped in {@code levels} further arrays: nesting depth {@code levels} below the root. */
    private static String nested(int levels) {
        return "[".repeat(levels + 1) + "]".repeat(levels + 1);
    }

    @Test
    void nestingOf64LevelsIsAcceptedAnd65IsRefused() {
        assertThat(Json.read(nested(64))).isInstanceOf(java.util.List.class);
        assertThatThrownBy(() -> Json.read(nested(65)))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void theSameLimitHoldsForObjects() {
        assertThat(Json.read("{\"a\":".repeat(64) + "{}" + "}".repeat(64))).isInstanceOf(java.util.Map.class);
        assertThatThrownBy(() -> Json.read("{\"a\":".repeat(65) + "{}" + "}".repeat(65)))
                .isInstanceOf(WhatsappBusinessException.class)
                .hasMessageContaining("nesting deeper than 64");
    }
}
