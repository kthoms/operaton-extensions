/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The plugin's configuration: validation at startup and the freeze once the service exists. */
class PluginConfigurationTest {

    private static final List<Consumer<PdfConnectorPlugin>> SETTERS = List.of(
            p -> p.setTemplates(Map.of()),
            p -> p.setPageSize(PageSize.LETTER),
            p -> p.setMarginMillimetres(30),
            p -> p.setPageNumbers(true),
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxPages(1),
            p -> p.setMaxMergeDocuments(2),
            p -> p.setMaxMergeBytes(1),
            p -> p.setMaxTextLength(1),
            p -> p.setMaxHtmlLength(1),
            p -> p.setParseTimeoutMillis(1),
            p -> p.setMaxConcurrentParses(1),
            p -> p.setFontRegular("a.ttf"),
            p -> p.setFontBold("a.ttf"),
            p -> p.setFontItalic("a.ttf"),
            p -> p.setFontBoldItalic("a.ttf"),
            p -> p.setFontMono("a.ttf"),
            p -> p.setRegisterDelegateBean(false));

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            PdfConnectorPlugin plugin = new PdfConnectorPlugin();
            plugin.getService();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin))
                    .as("setter #%d after getService()", i)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("configuration is frozen after the engine started");
        }
    }

    @Test
    void everySetterThrowsAfterTheDelegateWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            PdfConnectorPlugin plugin = new PdfConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin))
                    .as("setter #%d after getDelegate()", i)
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreeze() {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        plugin.setMarginMillimetres(30);
        plugin.setMaxMergeDocuments(7);
        plugin.setMaxMergeBytes(1234);
        plugin.setMaxTextLength(99);
        plugin.setMaxHtmlLength(88);
        plugin.setParseTimeoutMillis(5000);
        plugin.setMaxConcurrentParses(7);

        var settings = plugin.getService().settings();
        assertThat(settings.marginMillimetres()).isEqualTo(30);
        assertThat(settings.maxMergeDocuments()).isEqualTo(7);
        assertThat(settings.maxMergeBytes()).isEqualTo(1234);
        assertThat(settings.maxTextLength()).isEqualTo(99);
        assertThat(settings.maxHtmlLength()).isEqualTo(88);
        assertThat(settings.parseTimeoutMillis()).isEqualTo(5000);
        assertThat(settings.maxConcurrentParses()).isEqualTo(7);
        plugin.close();
    }

    @Test
    void theParseBoundsDefaultToThirtySecondsAndFourParses() {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        assertThat(plugin.getService().settings().parseTimeoutMillis()).isEqualTo(30_000);
        assertThat(plugin.getService().settings().maxConcurrentParses()).isEqualTo(4);
        plugin.close();
    }

    @Test
    void aParseTimeoutOrCapBelowOneFailsWhenTheServiceIsCreated() {
        List<Consumer<PdfConnectorPlugin>> invalid = List.of(
                p -> p.setParseTimeoutMillis(0),
                p -> p.setParseTimeoutMillis(-1),
                p -> p.setMaxConcurrentParses(0),
                p -> p.setMaxConcurrentParses(1001),
                p -> p.setMaxConcurrentParses(Integer.MAX_VALUE));
        String[] names = {
            "parseTimeoutMillis",
            "parseTimeoutMillis",
            "maxConcurrentParses",
            "maxConcurrentParses",
            "maxConcurrentParses"
        };
        for (int i = 0; i < invalid.size(); i++) {
            PdfConnectorPlugin plugin = new PdfConnectorPlugin();
            invalid.get(i).accept(plugin);
            assertThatThrownBy(plugin::getService)
                    .as("invalid setting #%d", i)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageMatching("(?s).*" + names[i] + " must be (positive|between 1 and 1000, got .*).*");
        }
    }

    @Test
    void closeIsIdempotentAndSafeBeforeTheServiceExists() {
        PdfConnectorPlugin fresh = new PdfConnectorPlugin();
        fresh.close();
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        plugin.getService();
        plugin.close();
        plugin.close();
    }

    @Test
    void nonFiniteAndOutOfRangeConfigurationFailsWhenTheServiceIsCreated() {
        for (double margin : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 9, 61}) {
            PdfConnectorPlugin plugin = new PdfConnectorPlugin();
            plugin.setMarginMillimetres(margin);
            assertThatThrownBy(plugin::getService)
                    .as("margin %s", margin)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("between 10 and 60");
        }
    }

    @Test
    void aFailedValidationLeavesThePluginConfigurable() {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        plugin.setMarginMillimetres(Double.NaN);
        assertThatThrownBy(plugin::getService).isInstanceOf(IllegalArgumentException.class);

        plugin.setMarginMillimetres(25);
        assertThat(plugin.getService().settings().marginMillimetres()).isEqualTo(25);
    }
}
