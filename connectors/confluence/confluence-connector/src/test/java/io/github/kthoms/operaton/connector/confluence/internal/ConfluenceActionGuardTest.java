/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The bound handed to the string-variable-limit guard for results that hold only ids and a file name. */
class ConfluenceActionGuardTest {

    private static int bound(String pageId, String fileName) {
        List<Integer> seen = new ArrayList<>();
        ConfluenceAction.guardShortResult(seen::add, pageId, fileName);
        assertThat(seen).hasSize(1);
        return seen.get(0);
    }

    @Test
    void commentAndAttachmentResultsAreBoundedByTheirIdsAndFileNameNotByAPageUrl() {
        assertThat(bound("4711", null)).isEqualTo(255);
        assertThat(bound("4711", "report.txt")).isEqualTo(255);
        assertThat(bound("4711", "f".repeat(255))).isEqualTo(255);
        assertThat(bound("9".repeat(300), null)).isEqualTo(300);
        assertThat(bound("4711", "f".repeat(400))).isEqualTo(400);
    }
}
