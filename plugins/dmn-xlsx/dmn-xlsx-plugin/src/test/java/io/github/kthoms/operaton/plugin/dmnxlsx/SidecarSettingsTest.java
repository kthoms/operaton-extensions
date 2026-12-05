/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.dmnxlsx.converter.ConversionOptions;
import io.github.kthoms.operaton.plugin.dmnxlsx.converter.Layout;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SidecarSettingsTest {

    private static ConversionOptions apply(String yaml) {
        return SidecarSettings.apply(yaml.getBytes(StandardCharsets.UTF_8), ConversionOptions.defaults());
    }

    @Test
    void columnsImplyTheStaticLayout() {
        ConversionOptions options = apply("---\ninputs: ['A', 'B']\noutputs: ['C']\n");

        assertThat(options.layout()).isEqualTo(Layout.STATIC);
        assertThat(options.inputColumns()).containsExactly("A", "B");
        assertThat(options.outputColumns()).containsExactly("C");
    }

    @Test
    void numbersAreAcceptedAsHistoryTimeToLiveAndOtherScalars() {
        ConversionOptions options = apply("historyTimeToLive: 30\nsheet: Rules\ndecisionId: d1\nlayout: advanced\n");

        assertThat(options.historyTimeToLive()).isEqualTo("30");
        assertThat(options.sheet()).isEqualTo("Rules");
        assertThat(options.decisionId()).isEqualTo("d1");
        assertThat(options.layout()).isEqualTo(Layout.ADVANCED);
    }

    @Test
    void anEmptyHistoryTimeToLiveMeansNone() {
        assertThat(apply("historyTimeToLive:\n").historyTimeToLive()).isEmpty();
        assertThat(apply("historyTimeToLive: ''\n").historyTimeToLive()).isEmpty();
    }

    @Test
    void textKeysMustBeQuotedWhenYamlWouldCoerceThem() {
        assertThatThrownBy(() -> apply("sheet: No\n"))
                .hasMessage("'sheet' must be quoted text, for example sheet: 'value', not false");
        assertThatThrownBy(() -> apply("sheet: 2026-01-01\n")).hasMessageContaining("'sheet' must be quoted text");
        assertThatThrownBy(() -> apply("decisionId: 12\n")).hasMessageContaining("'decisionId' must be quoted text");
        assertThatThrownBy(() -> apply("layout:\n")).hasMessageContaining("'layout' must be quoted text");
        assertThatThrownBy(() -> apply("historyTimeToLive: true\n"))
                .hasMessageContaining("'historyTimeToLive' must be an ISO-8601 duration");
        assertThat(apply("sheet: '2026'\n").sheet()).isEqualTo("2026");
    }

    @Test
    void anEmptyFileKeepsTheDefaults() {
        assertThat(apply("")).isEqualTo(ConversionOptions.defaults());
    }

    @Test
    void rejectsBadFiles() {
        assertThatThrownBy(() -> apply("- a\n- b\n")).hasMessageContaining("expected a YAML mapping");
        assertThatThrownBy(() -> apply("foo: 1\n")).hasMessageContaining("unknown key 'foo'");
        assertThatThrownBy(() -> apply("layout: grid\n"))
                .hasMessageContaining("layout must be simple, static or advanced");
        assertThatThrownBy(() -> apply("layout: advanced\ninputs: ['A']\n"))
                .hasMessageContaining("inputs and outputs require layout static");
        assertThatThrownBy(() -> apply("inputs: A\noutputs: ['B']\n")).hasMessageContaining("must be a list");
        assertThatThrownBy(() -> apply("inputs: ['A']\n")).hasMessageContaining("at least one output column");
        assertThatThrownBy(() -> apply("sheet: [a]\n")).hasMessageContaining("must be a single value");
        assertThatThrownBy(() -> apply("a: [unclosed\n")).hasMessageContaining("not valid YAML");
    }
}
