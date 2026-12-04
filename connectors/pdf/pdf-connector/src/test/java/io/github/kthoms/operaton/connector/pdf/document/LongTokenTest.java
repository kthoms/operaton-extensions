/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.pages;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Line breaking of a huge unbreakable token has to be linear in its length, not quadratic. */
class LongTokenTest {

    @Test
    @Timeout(value = 20, unit = java.util.concurrent.TimeUnit.SECONDS)
    void aVeryLongUnbreakableTokenIsLaidOutInLinearTime() {
        PdfService service = new PdfService(
                new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 50L << 20, 5000),
                io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry.empty());
        String token = "x".repeat(1_500_000);

        long start = System.nanoTime();
        PdfService.Document document =
                service.generate("<p>{{t}}</p>", null, Map.of("t", token), null, null, null, null);
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(document.pages()).isGreaterThan(100).isEqualTo(pages(document.bytes()));
        assertThat(took).isLessThan(Duration.ofSeconds(15));
    }
}
