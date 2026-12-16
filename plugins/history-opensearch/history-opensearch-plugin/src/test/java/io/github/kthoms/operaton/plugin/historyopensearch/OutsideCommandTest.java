/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Without an engine command, Operaton 2.0/2.1 return null and 2.2 throws: the handler fails the same way on all. */
class OutsideCommandTest {

    @Test
    void failsWithTheHandlersOwnExceptionOutsideACommand() {
        HistoryOpenSearchPlugin plugin = new HistoryOpenSearchPlugin();
        plugin.setSendMode(SendMode.SYNC);
        OpenSearchHistoryEventHandler handler =
                new OpenSearchHistoryEventHandler(plugin.validate(), new ObjectMapper(), "outside-command");
        try {
            assertThatThrownBy(() -> handler.handleEvents(List.of()))
                    .isExactlyInstanceOf(HistoryOpenSearchException.class)
                    .hasMessageContaining("inside an engine command");
        } finally {
            handler.close();
        }
    }
}
