/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.connector.TikaConnector;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The plugin's configuration: validation at startup, the freeze once the service exists, and the lifecycle. */
class PluginConfigurationTest {

    private static final List<Consumer<TikaConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxTextLength(1),
            p -> p.setParseTimeoutMillis(1),
            p -> p.setMaxConcurrentParses(1),
            p -> p.setMaxMetadataEntries(1),
            p -> p.setMaxMetadataValueLength(1),
            p -> p.setMaxMetadataValues(1),
            p -> p.setMaxUnpackedBytes(1),
            p -> p.setStringVariableLimit(100),
            p -> p.setRegisterDelegateBean(false));

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            TikaConnectorPlugin plugin = new TikaConnectorPlugin();
            plugin.getService();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin))
                    .as("setter #%d after getService()", i)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("configuration is frozen after the engine started");
            plugin.close();
        }
    }

    @Test
    void everySetterThrowsAfterTheDelegateWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            TikaConnectorPlugin plugin = new TikaConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin))
                    .as("setter #%d after getDelegate()", i)
                    .isInstanceOf(IllegalStateException.class);
            plugin.close();
        }
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();

        assertThat(plugin.getService().settings()).isEqualTo(TikaService.Settings.defaults());
        assertThat(plugin.getStringVariableLimit()).isEqualTo(2000);
        plugin.close();
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreeze() {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();
        plugin.setMaxDocumentBytes(1234);
        plugin.setMaxTextLength(99);
        plugin.setParseTimeoutMillis(5000);
        plugin.setMaxConcurrentParses(7);
        plugin.setMaxMetadataEntries(11);
        plugin.setMaxMetadataValueLength(222);
        plugin.setMaxMetadataValues(3);
        plugin.setMaxUnpackedBytes(4321);

        assertThat(plugin.getService().settings())
                .isEqualTo(new TikaService.Settings(1234, 99, 5000, 7, 11, 222, 3, 4321));
        plugin.close();
    }

    @Test
    void everyLimitBelowOneFailsWhenTheServiceIsCreated() {
        List<Consumer<TikaConnectorPlugin>> invalid = List.of(
                p -> p.setMaxDocumentBytes(0),
                p -> p.setMaxTextLength(0),
                p -> p.setParseTimeoutMillis(-1),
                p -> p.setMaxConcurrentParses(0),
                p -> p.setMaxConcurrentParses(1001),
                p -> p.setMaxConcurrentParses(Integer.MAX_VALUE),
                p -> p.setMaxMetadataEntries(0),
                p -> p.setMaxMetadataValueLength(0),
                p -> p.setMaxMetadataValues(0),
                p -> p.setMaxUnpackedBytes(0));
        for (int i = 0; i < invalid.size(); i++) {
            TikaConnectorPlugin plugin = new TikaConnectorPlugin();
            invalid.get(i).accept(plugin);
            assertThatThrownBy(plugin::getService)
                    .as("invalid setting #%d", i)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageMatching(
                            "(?s).*(must be positive|maxConcurrentParses must be between 1 and 1000, got .*).*");
        }
    }

    @Test
    void theLimitsMustFitWhatTheStorageCanHold() {
        TikaConnectorPlugin tooLarge = new TikaConnectorPlugin();
        tooLarge.setMaxDocumentBytes(Integer.MAX_VALUE);
        assertThatThrownBy(tooLarge::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxDocumentBytes must be at most");

        TikaConnectorPlugin above4000 = new TikaConnectorPlugin();
        above4000.setStringVariableLimit(4000);
        above4000.setMaxMetadataValueLength(4001);
        assertThatThrownBy(above4000::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxMetadataValueLength (4001) must not be above the stringVariableLimit (4000)");
    }

    @Test
    void aMetadataValueLimitAboveTheStringVariableLimitStopsTheStartAtTheBoundary() {
        TikaConnectorPlugin above = new TikaConnectorPlugin();
        above.setStringVariableLimit(500);
        above.setMaxMetadataValueLength(501);
        assertThatThrownBy(above::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxMetadataValueLength (501) must not be above the stringVariableLimit (500)");

        TikaConnectorPlugin atLimit = new TikaConnectorPlugin();
        atLimit.setStringVariableLimit(500);
        atLimit.setMaxMetadataValueLength(500);
        assertThat(atLimit.getService().settings().maxMetadataValueLength()).isEqualTo(500);
        atLimit.close();

        // the defaults agree with each other: 2000 and 2000, and raising the string limit to 4000 is fine
        TikaConnectorPlugin raised = new TikaConnectorPlugin();
        raised.setStringVariableLimit(4000);
        assertThat(raised.getService().settings().maxMetadataValueLength()).isEqualTo(2000);
        raised.close();
    }

    @Test
    void aFailedValidationLeavesThePluginConfigurable() {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();
        plugin.setMaxTextLength(0);
        assertThatThrownBy(plugin::getService).isInstanceOf(IllegalArgumentException.class);

        plugin.setMaxTextLength(25);
        assertThat(plugin.getService().settings().maxTextLength()).isEqualTo(25);
        plugin.close();
    }

    @Test
    void closeIsIdempotentAndSafeBeforeTheServiceExists() {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();
        plugin.close();
        plugin.getService();
        plugin.close();
        plugin.close();

        assertThatThrownBy(() -> plugin.getService().detect(Fixtures.pngHeader(), null))
                .hasMessage("The Tika service is closed");
    }

    @Test
    void theConnectorHasTheDocumentedIdAndTheDelegateBeanTheDocumentedName() {
        assertThat(TikaConnector.ID).isEqualTo("tika");
        assertThat(TikaConnectorPlugin.DELEGATE_BEAN).isEqualTo("tika");
    }
}
