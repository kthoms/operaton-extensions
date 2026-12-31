/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * {@code max-concurrent-parses} is bounded to 1..1000: close() releases extra permits to wake waiters, and a limit near
 * Integer.MAX_VALUE made the Semaphore throw {@code Error: Maximum permit count exceeded}.
 */
class MaxConcurrentParsesBoundTest {

    private static PdfService.Settings settings(int concurrent) {
        return new PdfService.Settings(
                PageSize.A4,
                20,
                false,
                FontConfig.builtIn(),
                50L << 20,
                500,
                50,
                100L << 20,
                10_000_000,
                5_000_000,
                30_000,
                concurrent);
    }

    @Test
    void theUpperBoundIsAcceptedAndCloseCompletesWithoutError() {
        PdfService service = new PdfService(
                settings(1000), io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry.empty());
        assertThatCode(service::close).doesNotThrowAnyException();
        assertThatCode(service::close).doesNotThrowAnyException();
    }

    @Test
    void aValueAboveTheBoundIsRejectedNamingThePropertyAndTheRange() {
        assertThatThrownBy(() -> settings(1001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentParses must be between 1 and 1000, got 1001");
        assertThatThrownBy(() -> settings(Integer.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentParses must be between 1 and 1000, got " + Integer.MAX_VALUE);
        assertThat(settings(1).maxConcurrentParses()).isEqualTo(1);
        assertThat(settings(1000).maxConcurrentParses()).isEqualTo(1000);
    }
}
