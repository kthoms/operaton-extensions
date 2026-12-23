/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    static final Iso20022ConnectorPlugin PLUGIN = new Iso20022ConnectorPlugin();

    static {
        PLUGIN.setMaxEntries(2);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static final List<Consumer<Iso20022ConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxXmlDepth(8),
            p -> p.setMaxXmlElements(1),
            p -> p.setMaxEntries(1),
            p -> p.setMaxPayments(1),
            p -> p.setRegisterDelegateBean(false));

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void theConfiguredLimitAppliesToTheConnectorInTheEngine() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "statement",
                                        Variables.fileValue("s.xml")
                                                .file(fixture("camt053-month-end.xml"))
                                                .create())))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The message has more Ntry elements than the limit of 2 (maxEntries)");
    }

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            Iso20022ConnectorPlugin plugin = new Iso20022ConnectorPlugin();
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
            Iso20022ConnectorPlugin plugin = new Iso20022ConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void invalidLimitsFailWhenTheServiceIsCreatedAndLeaveThePluginConfigurable() {
        for (Consumer<Iso20022ConnectorPlugin> invalid : List.<Consumer<Iso20022ConnectorPlugin>>of(
                p -> p.setMaxDocumentBytes(0),
                p -> p.setMaxXmlDepth(3),
                p -> p.setMaxXmlDepth(1001),
                p -> p.setMaxXmlElements(0),
                p -> p.setMaxEntries(0),
                p -> p.setMaxPayments(0))) {
            Iso20022ConnectorPlugin plugin = new Iso20022ConnectorPlugin();
            invalid.accept(plugin);
            assertThatThrownBy(plugin::getService).isInstanceOf(IllegalArgumentException.class);
        }
        Iso20022ConnectorPlugin plugin = new Iso20022ConnectorPlugin();
        plugin.setMaxEntries(0);
        assertThatThrownBy(plugin::getService).hasMessage("maxEntries must be at least 1, got 0");
        plugin.setMaxEntries(5);
        assertThat(plugin.getService().settings().maxEntries()).isEqualTo(5);
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreezeAndTheDefaultsAreTheDocumentedOnes() {
        assertThat(new Iso20022ConnectorPlugin().getService().settings())
                .isEqualTo(new io.github.kthoms.operaton.connector.iso20022.message.Settings(
                        10L * 1024 * 1024, 32, 1_000_000, 50_000, 10_000));

        Iso20022ConnectorPlugin plugin = new Iso20022ConnectorPlugin();
        plugin.setMaxDocumentBytes(1000);
        plugin.setMaxXmlDepth(9);
        plugin.setMaxXmlElements(77);
        plugin.setMaxEntries(5);
        plugin.setMaxPayments(3);

        var settings = plugin.getService().settings();
        assertThat(settings.maxDocumentBytes()).isEqualTo(1000);
        assertThat(settings.maxXmlDepth()).isEqualTo(9);
        assertThat(settings.maxXmlElements()).isEqualTo(77);
        assertThat(settings.maxEntries()).isEqualTo(5);
        assertThat(settings.maxPayments()).isEqualTo(3);
    }
}
