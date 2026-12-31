/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.invoice.Settings;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;

/** The plugin's configuration: the limits reach the connector, validation at startup, the freeze. */
class PluginConfigurationTest {

    static final EInvoiceConnectorPlugin PLUGIN = new EInvoiceConnectorPlugin();

    static {
        PLUGIN.setMaxLines(1);
        PLUGIN.setMaxXmlElements(50);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static final List<Consumer<EInvoiceConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxXmlDepth(8),
            p -> p.setMaxXmlElements(1),
            p -> p.setMaxLines(1),
            p -> p.setParseTimeoutMillis(1),
            p -> p.setMaxConcurrentParses(1),
            p -> p.setRegisterDelegateBean(false));

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void theConfiguredLimitAppliesToTheConnectorInTheEngine() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "incoming",
                                        Variables.fileValue("i.xml")
                                                .file(Samples.fixture("xrechnung-ubl.xml"))
                                                .create())))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("maxXmlElements");
    }

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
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
            EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void invalidLimitsFailWhenTheServiceIsCreatedAndLeaveThePluginConfigurable() {
        for (Consumer<EInvoiceConnectorPlugin> invalid : List.<Consumer<EInvoiceConnectorPlugin>>of(
                p -> p.setMaxDocumentBytes(0),
                p -> p.setMaxXmlDepth(3),
                p -> p.setMaxXmlDepth(1001),
                p -> p.setMaxXmlElements(0),
                p -> p.setMaxLines(0),
                p -> p.setParseTimeoutMillis(0),
                p -> p.setParseTimeoutMillis(-1),
                p -> p.setMaxConcurrentParses(0),
                p -> p.setMaxConcurrentParses(-1))) {
            EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
            invalid.accept(plugin);
            assertThatThrownBy(plugin::getService).isInstanceOf(IllegalArgumentException.class);
        }
        EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
        plugin.setMaxLines(0);
        assertThatThrownBy(plugin::getService).hasMessage("maxLines must be at least 1, got 0");
        plugin.setMaxLines(5);
        assertThat(plugin.getService().settings().maxLines()).isEqualTo(5);
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreezeAndTheDefaultsAreTheDocumentedOnes() {
        assertThat(new EInvoiceConnectorPlugin().getService().settings())
                .isEqualTo(new Settings(20L * 1024 * 1024, 32, 1_000_000, 10_000));

        EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
        plugin.setMaxDocumentBytes(1000);
        plugin.setMaxXmlDepth(9);
        plugin.setMaxXmlElements(77);
        plugin.setMaxLines(5);
        plugin.setParseTimeoutMillis(5000);
        plugin.setMaxConcurrentParses(7);

        Settings settings = plugin.getService().settings();
        assertThat(settings.maxDocumentBytes()).isEqualTo(1000);
        assertThat(settings.maxXmlDepth()).isEqualTo(9);
        assertThat(settings.maxXmlElements()).isEqualTo(77);
        assertThat(settings.maxLines()).isEqualTo(5);
        assertThat(settings.parseTimeoutMillis()).isEqualTo(5000);
        assertThat(settings.maxConcurrentParses()).isEqualTo(7);
        plugin.close();
    }

    @Test
    void theParseBoundsDefaultToThirtySecondsAndFourParses() {
        EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
        assertThat(plugin.getService().settings().parseTimeoutMillis()).isEqualTo(30_000);
        assertThat(plugin.getService().settings().maxConcurrentParses()).isEqualTo(4);
        plugin.close();
    }

    @Test
    void aParseTimeoutOrCapBelowOneNamesTheSettingWhenTheServiceIsCreated() {
        String[] names = {
            "parseTimeoutMillis",
            "parseTimeoutMillis",
            "maxConcurrentParses",
            "maxConcurrentParses",
            "maxConcurrentParses",
            "maxConcurrentParses"
        };
        List<Consumer<EInvoiceConnectorPlugin>> invalid = List.of(
                p -> p.setParseTimeoutMillis(0),
                p -> p.setParseTimeoutMillis(-1),
                p -> p.setMaxConcurrentParses(0),
                p -> p.setMaxConcurrentParses(-1),
                p -> p.setMaxConcurrentParses(1001),
                p -> p.setMaxConcurrentParses(Integer.MAX_VALUE));
        for (int i = 0; i < invalid.size(); i++) {
            EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
            invalid.get(i).accept(plugin);
            assertThatThrownBy(plugin::getService)
                    .as("invalid setting #%d", i)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageMatching("(?s).*" + names[i] + " must be (positive|between 1 and 1000, got .*).*");
        }
    }

    @Test
    void closeIsIdempotentSafeBeforeTheServiceExistsAndStopsLaterParses() {
        new EInvoiceConnectorPlugin().close();
        EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
        var service = plugin.getService();
        plugin.close();
        plugin.close();
        byte[] xml = Samples.fixture("xrechnung-ubl.xml");
        assertThatThrownBy(() -> service.parse(xml)).hasMessage("The E-Invoice service is closed");
    }
}
