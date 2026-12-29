/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.spreadsheet.SpreadsheetConnectorPlugin;
import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetDelegate;
import io.github.kthoms.operaton.connector.spreadsheet.document.Settings;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class SpreadsheetConnectorAutoConfigurationTest {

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
            {"parse-timeout=0s", "parseTimeoutMillis must be positive"},
            {"parse-timeout=-1s", "parseTimeoutMillis must be positive"},
            {"max-concurrent-parses=0", "maxConcurrentParses must be positive"}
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
}
