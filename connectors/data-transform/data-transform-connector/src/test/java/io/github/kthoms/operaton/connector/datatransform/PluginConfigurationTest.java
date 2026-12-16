/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.datatransform.transform.ExpressionSource;
import io.github.kthoms.operaton.connector.datatransform.transform.Settings;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The plugin's configuration: values reach the service, validation at startup, the freeze. */
class PluginConfigurationTest {

    private static final List<Consumer<DataTransformConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxInputBytes(1),
            p -> p.setMaxOutputBytes(1),
            p -> p.setMaxExpressionBytes(1),
            p -> p.setMaxEvaluationTimeMillis(1),
            p -> p.setMaxRecursionDepth(1),
            p -> p.setStringVariableLimit(1),
            p -> p.setExpressionSources("inline"),
            p -> p.setRegisterDelegateBean(false));

    @Test
    void defaultsAreTheDocumentedOnes() {
        assertThat(new DataTransformConnectorPlugin().getService().settings()).isEqualTo(Settings.defaults());
    }

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            DataTransformConnectorPlugin plugin = new DataTransformConnectorPlugin();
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
            DataTransformConnectorPlugin plugin = new DataTransformConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void invalidLimitsFailWhenTheServiceIsCreatedAndLeaveThePluginConfigurable() {
        DataTransformConnectorPlugin plugin = new DataTransformConnectorPlugin();
        plugin.setMaxRecursionDepth(0);

        assertThatThrownBy(plugin::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRecursionDepth must be between 1 and 1000, got 0");
        plugin.setMaxRecursionDepth(5);
        assertThat(plugin.getService().settings().maxRecursionDepth()).isEqualTo(5);
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreeze() {
        DataTransformConnectorPlugin plugin = new DataTransformConnectorPlugin();
        plugin.setMaxInputBytes(1000);
        plugin.setMaxOutputBytes(2000);
        plugin.setMaxExpressionBytes(300);
        plugin.setMaxEvaluationTimeMillis(4000);
        plugin.setMaxRecursionDepth(7);
        plugin.setStringVariableLimit(4000);
        plugin.setExpressionSources("variable, deployment");

        Settings settings = plugin.getService().settings();

        assertThat(settings.maxInputBytes()).isEqualTo(1000);
        assertThat(settings.maxOutputBytes()).isEqualTo(2000);
        assertThat(settings.maxExpressionBytes()).isEqualTo(300);
        assertThat(settings.maxEvaluationMillis()).isEqualTo(4000);
        assertThat(settings.maxRecursionDepth()).isEqualTo(7);
        assertThat(settings.stringVariableLimit()).isEqualTo(4000);
        assertThat(settings.expressionSources())
                .containsExactlyInAnyOrder(ExpressionSource.VARIABLE, ExpressionSource.DEPLOYMENT);
    }

    @Test
    void anUnknownOrEmptyExpressionSourceStopsTheStartup() {
        DataTransformConnectorPlugin unknown = new DataTransformConnectorPlugin();
        unknown.setExpressionSources("inline,file");
        DataTransformConnectorPlugin empty = new DataTransformConnectorPlugin();
        empty.setExpressionSources(" ");
        DataTransformConnectorPlugin blankEntry = new DataTransformConnectorPlugin();
        blankEntry.setExpressionSources("inline,");

        assertThatThrownBy(unknown::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown expression source 'file'; known: inline, deployment, variable");
        assertThatThrownBy(empty::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expressionSources must name at least one");
        assertThatThrownBy(blankEntry::getService).isInstanceOf(IllegalArgumentException.class);
    }
}
