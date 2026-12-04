/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.dmnxlsx.XlsxDmnPlugin;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DmnXlsxAutoConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DmnXlsxAutoConfiguration.class));

    @Test
    void registersThePluginWithTheDefaults() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(XlsxDmnPlugin.class);
            XlsxDmnPlugin plugin = context.getBean(XlsxDmnPlugin.class);
            assertThat(plugin.getResourceSuffix()).isEqualTo(".dmn.xlsx");
            assertThat(plugin.getHistoryTimeToLive()).isEqualTo("P180D");
            assertThat(plugin.getLayout()).isEqualTo("simple");
            assertThat(plugin.getMaxWorkbookBytes()).isEqualTo(10L * 1024 * 1024);
        });
    }

    @Test
    void registersThePluginWithTheBoundProperties() {
        runner.withPropertyValues(
                        "operaton.extensions.plugin.dmn-xlsx.resource-suffix=.xlsx",
                        "operaton.extensions.plugin.dmn-xlsx.history-time-to-live=P30D",
                        "operaton.extensions.plugin.dmn-xlsx.layout=advanced",
                        "operaton.extensions.plugin.dmn-xlsx.max-workbook-bytes=2048")
                .run(context -> {
                    XlsxDmnPlugin plugin = context.getBean(XlsxDmnPlugin.class);
                    assertThat(plugin.getResourceSuffix()).isEqualTo(".xlsx");
                    assertThat(plugin.getHistoryTimeToLive()).isEqualTo("P30D");
                    assertThat(plugin.getLayout()).isEqualTo("advanced");
                    assertThat(plugin.getMaxWorkbookBytes()).isEqualTo(2048);
                });
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("operaton.extensions.plugin.dmn-xlsx.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(XlsxDmnPlugin.class));
    }

    @Test
    void backsOffForAUserDefinedPlugin() {
        XlsxDmnPlugin own = new XlsxDmnPlugin();
        runner.withBean(XlsxDmnPlugin.class, () -> own)
                .run(context -> assertThat(context.getBean(XlsxDmnPlugin.class)).isSameAs(own));
    }
}
