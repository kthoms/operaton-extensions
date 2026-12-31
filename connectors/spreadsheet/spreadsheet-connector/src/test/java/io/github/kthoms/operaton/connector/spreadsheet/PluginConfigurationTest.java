/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;

/** The plugin's configuration: the limits reach the connector, validation at startup, the freeze. */
class PluginConfigurationTest {

    static final SpreadsheetConnectorPlugin PLUGIN = new SpreadsheetConnectorPlugin();

    static {
        PLUGIN.setMaxRows(2);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static final List<Consumer<SpreadsheetConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxRows(1),
            p -> p.setMaxColumns(1),
            p -> p.setMaxCellLength(1),
            p -> p.setMaxUncompressedBytes(1),
            p -> p.setMaxZipEntries(1),
            p -> p.setMaxCells(1),
            p -> p.setParseTimeoutMillis(1),
            p -> p.setMaxConcurrentParses(1),
            p -> p.setRegisterDelegateBean(false));

    @Test
    @Deployment(resources = "bpmn/read-connector.bpmn")
    void theConfiguredLimitAppliesToTheConnectorInTheEngine() {
        FileValue upload = Variables.fileValue("products.csv")
                .file(fixture("products.csv"))
                .create();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("read-connector", Variables.putValueTyped("upload", upload)))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The document has more than 2 rows (maxRows)");
    }

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            SpreadsheetConnectorPlugin plugin = new SpreadsheetConnectorPlugin();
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
            SpreadsheetConnectorPlugin plugin = new SpreadsheetConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void invalidLimitsFailWhenTheServiceIsCreatedAndLeaveThePluginConfigurable() {
        SpreadsheetConnectorPlugin plugin = new SpreadsheetConnectorPlugin();
        plugin.setMaxRows(0);
        assertThatThrownBy(plugin::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRows must be between 1 and 1048575");

        plugin.setMaxRows(5);
        assertThat(plugin.getService().settings().maxRows()).isEqualTo(5);
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreeze() {
        SpreadsheetConnectorPlugin plugin = new SpreadsheetConnectorPlugin();
        plugin.setMaxDocumentBytes(1000);
        plugin.setMaxColumns(7);
        plugin.setMaxCellLength(99);
        plugin.setMaxUncompressedBytes(5000);
        plugin.setMaxZipEntries(12);
        plugin.setMaxCells(3456);
        plugin.setParseTimeoutMillis(5000);
        plugin.setMaxConcurrentParses(7);

        var settings = plugin.getService().settings();
        assertThat(settings.maxDocumentBytes()).isEqualTo(1000);
        assertThat(settings.maxColumns()).isEqualTo(7);
        assertThat(settings.maxCellLength()).isEqualTo(99);
        assertThat(settings.maxUncompressedBytes()).isEqualTo(5000);
        assertThat(settings.maxZipEntries()).isEqualTo(12);
        assertThat(settings.maxCells()).isEqualTo(3456);
        assertThat(settings.parseTimeoutMillis()).isEqualTo(5000);
        assertThat(settings.maxConcurrentParses()).isEqualTo(7);
        plugin.close();
    }

    @Test
    void nonPositiveParseSettingsStopTheStart() {
        List<Consumer<SpreadsheetConnectorPlugin>> invalid = List.of(
                p -> p.setParseTimeoutMillis(0),
                p -> p.setParseTimeoutMillis(-1),
                p -> p.setMaxConcurrentParses(0),
                p -> p.setMaxConcurrentParses(-3),
                p -> p.setMaxConcurrentParses(1001),
                p -> p.setMaxConcurrentParses(Integer.MAX_VALUE));
        for (int i = 0; i < invalid.size(); i++) {
            SpreadsheetConnectorPlugin plugin = new SpreadsheetConnectorPlugin();
            invalid.get(i).accept(plugin);
            assertThatThrownBy(plugin::getService)
                    .as("invalid setting #%d", i)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageMatching(
                            "(?s).*(must be positive|maxConcurrentParses must be between 1 and 1000, got .*).*");
        }
    }
}
