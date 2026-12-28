/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi;

import static io.github.kthoms.operaton.connector.edi.Samples.ORDERS;
import static io.github.kthoms.operaton.connector.edi.Samples.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.edi.message.Settings;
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

    static final EdiConnectorPlugin PLUGIN = new EdiConnectorPlugin();

    static {
        PLUGIN.setMaxSegments(5);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static final List<Consumer<EdiConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxSegments(1),
            p -> p.setMaxErrors(1),
            p -> p.setMaxElementsPerSegment(1),
            p -> p.setRegisterDelegateBean(false));

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void theConfiguredLimitAppliesToTheConnectorInTheEngine() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "order",
                                        Variables.fileValue("o.edi")
                                                .file(bytes(ORDERS))
                                                .create())))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The document has more segments than the limit of 5 (maxSegments)");
    }

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            EdiConnectorPlugin plugin = new EdiConnectorPlugin();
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
            EdiConnectorPlugin plugin = new EdiConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void invalidLimitsFailWhenTheServiceIsCreatedAndLeaveThePluginConfigurable() {
        for (Consumer<EdiConnectorPlugin> invalid : List.<Consumer<EdiConnectorPlugin>>of(
                p -> p.setMaxDocumentBytes(0),
                p -> p.setMaxSegments(0),
                p -> p.setMaxErrors(0),
                p -> p.setMaxElementsPerSegment(0))) {
            EdiConnectorPlugin plugin = new EdiConnectorPlugin();
            invalid.accept(plugin);
            assertThatThrownBy(plugin::getService).isInstanceOf(IllegalArgumentException.class);
        }
        EdiConnectorPlugin plugin = new EdiConnectorPlugin();
        plugin.setMaxSegments(0);
        assertThatThrownBy(plugin::getService).hasMessage("maxSegments must be at least 1, got 0");
        plugin.setMaxSegments(5);
        assertThat(plugin.getService().settings().maxSegments()).isEqualTo(5);
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreezeAndTheDefaultsAreTheDocumentedOnes() {
        assertThat(new EdiConnectorPlugin().getService().settings())
                .isEqualTo(new Settings(10L * 1024 * 1024, 100_000, 100));

        EdiConnectorPlugin plugin = new EdiConnectorPlugin();
        plugin.setMaxDocumentBytes(1000);
        plugin.setMaxSegments(77);
        plugin.setMaxErrors(3);
        plugin.setMaxElementsPerSegment(9);
        assertThat(plugin.getService().settings()).isEqualTo(new Settings(1000, 77, 3, 9));
    }

    @Test
    void maxDocumentBytesAcceptsTheLargestSupportedValueAndRefusesTheNext() {
        EdiConnectorPlugin accepted = new EdiConnectorPlugin();
        accepted.setMaxDocumentBytes(2147483639L);
        assertThat(accepted.getService().settings().maxDocumentBytes()).isEqualTo(2147483639L);

        EdiConnectorPlugin refused = new EdiConnectorPlugin();
        refused.setMaxDocumentBytes(2147483640L);
        assertThatThrownBy(refused::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxDocumentBytes must be between 1 and 2147483639, got 2147483640");
    }
}
