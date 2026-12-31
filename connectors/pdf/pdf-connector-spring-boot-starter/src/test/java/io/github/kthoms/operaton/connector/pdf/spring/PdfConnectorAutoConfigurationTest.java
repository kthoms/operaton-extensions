/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.PdfConnectorPlugin;
import io.github.kthoms.operaton.connector.pdf.connector.PdfDelegate;
import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class PdfConnectorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PdfConnectorAutoConfiguration.class));

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(PdfConnectorPlugin.class);
            assertThat(context.getBean("pdf")).isInstanceOf(PdfDelegate.class);
            PdfService.Settings settings = context.getBean(PdfService.class).settings();
            assertThat(settings.pageSize()).isEqualTo(PageSize.A4);
            assertThat(settings.marginMillimetres()).isEqualTo(20);
            assertThat(settings.pageNumbers()).isFalse();
            assertThat(settings.maxDocumentBytes()).isEqualTo(50L * 1024 * 1024);
            assertThat(settings.maxPages()).isEqualTo(500);
            assertThat(settings.maxMergeDocuments()).isEqualTo(50);
            assertThat(settings.maxMergeBytes()).isEqualTo(100L * 1024 * 1024);
            assertThat(settings.maxTextLength()).isEqualTo(10_000_000);
            assertThat(settings.maxHtmlLength()).isEqualTo(5_000_000);
            assertThat(settings.parseTimeoutMillis()).isEqualTo(30_000);
            assertThat(settings.maxConcurrentParses()).isEqualTo(4);
        });
    }

    @Test
    void propertiesAreBoundOntoTheService() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.pdf.templates.invoice=classpath:templates/invoice.html",
                        "operaton.extensions.connector.pdf.page-size=letter",
                        "operaton.extensions.connector.pdf.margin=25",
                        "operaton.extensions.connector.pdf.page-numbers=true",
                        "operaton.extensions.connector.pdf.max-document-size=2MB",
                        "operaton.extensions.connector.pdf.max-pages=12",
                        "operaton.extensions.connector.pdf.max-merge-documents=7",
                        "operaton.extensions.connector.pdf.max-merge-size=3MB",
                        "operaton.extensions.connector.pdf.max-text-length=1234",
                        "operaton.extensions.connector.pdf.max-html-length=4321",
                        "operaton.extensions.connector.pdf.parse-timeout=7s",
                        "operaton.extensions.connector.pdf.max-concurrent-parses=3")
                .run(context -> {
                    PdfService service = context.getBean(PdfService.class);
                    assertThat(service.templates().names()).containsExactly("invoice");
                    assertThat(service.settings().pageSize()).isEqualTo(PageSize.LETTER);
                    assertThat(service.settings().marginMillimetres()).isEqualTo(25);
                    assertThat(service.settings().pageNumbers()).isTrue();
                    assertThat(service.settings().maxDocumentBytes()).isEqualTo(2L * 1024 * 1024);
                    assertThat(service.settings().maxPages()).isEqualTo(12);
                    assertThat(service.settings().maxMergeDocuments()).isEqualTo(7);
                    assertThat(service.settings().maxMergeBytes()).isEqualTo(3L * 1024 * 1024);
                    assertThat(service.settings().maxTextLength()).isEqualTo(1234);
                    assertThat(service.settings().maxHtmlLength()).isEqualTo(4321);
                    assertThat(service.settings().parseTimeoutMillis()).isEqualTo(7000);
                    assertThat(service.settings().maxConcurrentParses()).isEqualTo(3);
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.run(
                context -> assertThat(context.getBean(PdfConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues("operaton.extensions.connector.pdf.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(PdfConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
    }

    @Test
    void aStringVariableLimitOutsideOneTo4000StopsTheStartup() {
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues("operaton.extensions.connector.pdf.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void disabledConfiguresNothing() {
        runner.withPropertyValues("operaton.extensions.connector.pdf.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(PdfConnectorPlugin.class));
    }

    @Test
    void missingTemplateFileStopsTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.pdf.templates.a=classpath:nope.html")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("Template 'a'"));
    }

    @Test
    void invalidMarginStopsTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.pdf.margin=2")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("between 10 and 60"));
    }

    @Test
    void nonFiniteMarginStopsTheStartup() {
        for (String margin : new String[] {"NaN", "Infinity", "-Infinity"}) {
            runner.withPropertyValues("operaton.extensions.connector.pdf.margin=" + margin)
                    .run(context ->
                            assertThat(context).hasFailed().getFailure().hasStackTraceContaining("between 10 and 60"));
        }
    }

    @Test
    void invalidLimitsStopTheStartup() {
        for (String property :
                new String[] {"max-merge-documents=1", "max-merge-size=0B", "max-text-length=0", "max-html-length=0"}) {
            runner.withPropertyValues("operaton.extensions.connector.pdf." + property)
                    .run(context -> assertThat(context).as(property).hasFailed());
        }
    }

    @Test
    void aParseTimeoutOrCapBelowOneStopsTheStartupAndNamesTheLimit() {
        String[][] invalid = {
            {"parse-timeout=0s", "parse-timeout must be at least 1 ms"},
            {"parse-timeout=-1s", "parse-timeout must be at least 1 ms"},
            {"parse-timeout=500us", "parse-timeout must be at least 1 ms"},
            {"max-concurrent-parses=0", "max-concurrent-parses must be between 1 and 1000"},
            {"max-concurrent-parses=-1", "max-concurrent-parses must be between 1 and 1000"},
            {"max-concurrent-parses=1001", "max-concurrent-parses must be between 1 and 1000, got 1001"},
            {"max-concurrent-parses=2147483647", "max-concurrent-parses must be between 1 and 1000, got 2147483647"}
        };
        for (String[] property : invalid) {
            runner.withPropertyValues("operaton.extensions.connector.pdf." + property[0])
                    .run(context -> assertThat(context)
                            .as(property[0])
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(property[1]));
        }
    }

    @Test
    void theParseTimeoutConversionFailsNamingThePropertyAndSaturatesWhenHuge() {
        assertThatThrownBy(() -> PdfConnectorAutoConfiguration.parseTimeoutMillis(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("parse-timeout must be set");
        assertThatThrownBy(() -> PdfConnectorAutoConfiguration.parseTimeoutMillis(java.time.Duration.ofNanos(999_999)))
                .hasMessageStartingWith("parse-timeout must be at least 1 ms");
        for (java.time.Duration negative : new java.time.Duration[] {
            java.time.Duration.ofSeconds(Long.MIN_VALUE / 2), java.time.Duration.ofSeconds(Long.MIN_VALUE)
        }) {
            assertThatThrownBy(() -> PdfConnectorAutoConfiguration.parseTimeoutMillis(negative))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("parse-timeout must be at least 1 ms, got " + negative);
        }
        assertThat(PdfConnectorAutoConfiguration.parseTimeoutMillis(java.time.Duration.ofMillis(1)))
                .isEqualTo(1);
        assertThat(PdfConnectorAutoConfiguration.parseTimeoutMillis(java.time.Duration.ofDays(1)))
                .isEqualTo(86_400_000L);
        assertThat(PdfConnectorAutoConfiguration.parseTimeoutMillis(java.time.Duration.ofSeconds(Long.MAX_VALUE)))
                .isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void aHugeParseTimeoutDoesNotStopTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.pdf.parse-timeout=9223372036854775807ms")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void closingTheContextClosesThePluginAndWithItTheService() {
        runner.run(context -> {
            PdfConnectorPlugin plugin = context.getBean(PdfConnectorPlugin.class);
            PdfService service = plugin.getService();
            byte[] document = service.generate("<p>x</p>", null, java.util.Map.of(), null, null, null, null)
                    .bytes();
            assertThat(service.extractText(document, null, null, null, false).text())
                    .contains("x");
            context.close();
            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The PDF service is closed");
            // a second close (the plugin is idempotent) must not fail
            plugin.close();
        });
    }

    @Test
    void theServiceBeanHasNoDestroyMethodSoThePluginClosesItAfterTheEngine() {
        runner.run(context -> {
            assertThat(context.getBean(PdfService.class))
                    .isSameAs(context.getBean(PdfConnectorPlugin.class).getService());
            assertThat(context.getBeanFactory().getBeanDefinition("pdfService").getDestroyMethodName())
                    .isEmpty();
            // the context never closes the service on its own: it is still usable until the plugin is closed
            PdfService service = context.getBean(PdfService.class);
            ((org.springframework.beans.factory.support.DefaultSingletonBeanRegistry) context.getBeanFactory())
                    .destroySingleton("pdfService");
            byte[] document = service.generate("<p>y</p>", null, java.util.Map.of(), null, null, null, null)
                    .bytes();
            assertThat(service.extractText(document, null, null, null, false).text())
                    .contains("y");
        });
    }

    @Test
    void partialInANamedTemplateStopsTheStartup(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws java.io.IOException {
        java.nio.file.Path template = directory.resolve("t.html");
        java.nio.file.Files.writeString(template, "<p>{{> footer}}</p>");
        runner.withPropertyValues("operaton.extensions.connector.pdf.templates.t=" + template)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("partials are not supported: footer"));
    }

    @Test
    void fontFilesNeedARegularFont() {
        runner.withPropertyValues("operaton.extensions.connector.pdf.fonts.bold=/does/not/matter.ttf")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("needs a regular font file"));
    }
}
