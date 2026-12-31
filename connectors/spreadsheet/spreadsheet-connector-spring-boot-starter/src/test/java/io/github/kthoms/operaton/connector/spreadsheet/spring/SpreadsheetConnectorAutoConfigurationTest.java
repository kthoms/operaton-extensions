/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.SpreadsheetConnectorPlugin;
import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetDelegate;
import io.github.kthoms.operaton.connector.spreadsheet.document.Format;
import io.github.kthoms.operaton.connector.spreadsheet.document.Settings;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetOperationException;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class SpreadsheetConnectorAutoConfigurationTest {

    private static final byte[] CSV = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SpreadsheetConnectorAutoConfiguration.class));

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(SpreadsheetConnectorPlugin.class);
            assertThat(context.getBean("spreadsheet")).isInstanceOf(SpreadsheetDelegate.class);
            assertThat(context.getBean(SpreadsheetService.class).settings()).isEqualTo(Settings.defaults());
        });
    }

    @Test
    void propertiesAreBoundOntoTheService() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.spreadsheet.max-document-size=2MB",
                        "operaton.extensions.connector.spreadsheet.max-rows=12",
                        "operaton.extensions.connector.spreadsheet.max-columns=7",
                        "operaton.extensions.connector.spreadsheet.max-cell-length=99",
                        "operaton.extensions.connector.spreadsheet.max-uncompressed-size=3MB",
                        "operaton.extensions.connector.spreadsheet.max-zip-entries=15",
                        "operaton.extensions.connector.spreadsheet.max-cells=1234",
                        "operaton.extensions.connector.spreadsheet.parse-timeout=7s",
                        "operaton.extensions.connector.spreadsheet.max-concurrent-parses=3")
                .run(context -> assertThat(
                                context.getBean(SpreadsheetService.class).settings())
                        .isEqualTo(new Settings(2L * 1024 * 1024, 12, 7, 99, 3L * 1024 * 1024, 15, 1234, 7000, 3)));
    }

    @Test
    void disabledConfiguresNothing() {
        runner.withPropertyValues("operaton.extensions.connector.spreadsheet.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SpreadsheetConnectorPlugin.class));
    }

    @Test
    void invalidLimitStopsTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.spreadsheet.max-rows=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxRows"));
    }

    @Test
    void nonPositiveParseSettingsStopTheStartup() {
        String[][] invalid = {
            {"parse-timeout=0s", "parse-timeout must be at least 1 ms"},
            {"parse-timeout=-1s", "parse-timeout must be at least 1 ms"},
            {"parse-timeout=500us", "parse-timeout must be at least 1 ms"},
            {"max-concurrent-parses=0", "max-concurrent-parses must be between 1 and 1000"},
            {"max-concurrent-parses=-2", "max-concurrent-parses must be between 1 and 1000, got -2"},
            {"max-concurrent-parses=1001", "max-concurrent-parses must be between 1 and 1000, got 1001"},
            {"max-concurrent-parses=2147483647", "max-concurrent-parses must be between 1 and 1000, got 2147483647"}
        };
        for (String[] property : invalid) {
            runner.withPropertyValues("operaton.extensions.connector.spreadsheet." + property[0])
                    .run(context -> assertThat(context)
                            .as(property[0])
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(property[1]));
        }
    }

    @Test
    void aDelegateBeanOfTheApplicationIsKept() {
        runner.withBean("spreadsheet", String.class, () -> "mine")
                .run(context -> assertThat(context.getBean("spreadsheet")).isEqualTo("mine"));
    }

    @Test
    void theServiceBeanHasNoDestroyMethodBecauseThePluginOwnsClose() {
        runner.run(context -> assertThat(context.getBeanFactory()
                        .getBeanDefinition("spreadsheetService")
                        .getDestroyMethodName())
                .isEmpty());
    }

    @Test
    void closingTheContextClosesTheServiceThroughThePluginOnly() {
        AtomicReference<SpreadsheetService> service = new AtomicReference<>();
        AtomicReference<SpreadsheetConnectorPlugin> plugin = new AtomicReference<>();
        runner.run(context -> {
            service.set(context.getBean(SpreadsheetService.class));
            plugin.set(context.getBean(SpreadsheetConnectorPlugin.class));
            // the service is open while the context runs
            assertThat(service.get()
                            .read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
                            .rows())
                    .hasSize(1);
        });
        // the context is closed now: the plugin closed the service, so a read fails loudly
        assertThatThrownBy(() -> service.get().read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The spreadsheet service is closed");
    }

    @Test
    void closingThePluginClosesTheServiceAndIsIdempotent() {
        runner.run(context -> {
            SpreadsheetConnectorPlugin plugin = context.getBean(SpreadsheetConnectorPlugin.class);
            SpreadsheetService service = context.getBean(SpreadsheetService.class);
            plugin.close();
            plugin.close();
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The spreadsheet service is closed");
        });
    }

    @Test
    void aMissingParseTimeoutStopsTheStartupNamingTheProperty() {
        assertThatThrownBy(() -> SpreadsheetConnectorAutoConfiguration.parseTimeoutMillis(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("parse-timeout must be set");
        SpreadsheetConnectorProperties properties = new SpreadsheetConnectorProperties();
        properties.setParseTimeout(null);
        assertThatThrownBy(() -> new SpreadsheetConnectorAutoConfiguration().spreadsheetConnectorPlugin(properties))
                .hasMessage("parse-timeout must be set");
    }

    @Test
    void theParseTimeoutIsConvertedAtTheBoundaries() {
        // a hugely negative duration is not "huge": it fails the minimum, it does not saturate
        assertThatThrownBy(() -> SpreadsheetConnectorAutoConfiguration.parseTimeoutMillis(
                        Duration.ofSeconds(Long.MIN_VALUE / 2)))
                .hasMessageStartingWith("parse-timeout must be at least 1 ms, got ");
        assertThat(SpreadsheetConnectorAutoConfiguration.parseTimeoutMillis(Duration.ofMillis(1)))
                .isEqualTo(1);
        assertThat(SpreadsheetConnectorAutoConfiguration.parseTimeoutMillis(Duration.ofSeconds(30)))
                .isEqualTo(30_000);
        // a huge duration saturates instead of throwing an ArithmeticException
        assertThat(SpreadsheetConnectorAutoConfiguration.parseTimeoutMillis(ChronoUnit.FOREVER.getDuration()))
                .isEqualTo(Long.MAX_VALUE);
        assertThatThrownBy(() -> SpreadsheetConnectorAutoConfiguration.parseTimeoutMillis(Duration.ofNanos(999_999)))
                .hasMessageStartingWith("parse-timeout must be at least 1 ms");
    }
}
