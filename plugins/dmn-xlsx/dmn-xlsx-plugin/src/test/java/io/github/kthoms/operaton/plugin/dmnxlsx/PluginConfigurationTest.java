/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.persistence.deploy.Deployer;

class PluginConfigurationTest {

    @Test
    void preInitAppendsTheDeployerAndKeepsExistingPreDeployers() {
        Deployer existing = deployment -> {};
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setCustomPreDeployers(java.util.List.of(existing));

        new XlsxDmnPlugin().preInit(cfg);

        assertThat(cfg.getCustomPreDeployers()).hasSize(2);
        assertThat(cfg.getCustomPreDeployers().get(0)).isSameAs(existing);
        assertThat(cfg.getCustomPreDeployers().get(1)).isInstanceOf(XlsxDeployer.class);
    }

    @Test
    void preInitCreatesTheListWhenThereIsNone() {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();

        new XlsxDmnPlugin().preInit(cfg);

        assertThat(cfg.getCustomPreDeployers()).hasSize(1);
    }

    @Test
    void rejectsASuffixThatIsNotXlsx() {
        XlsxDmnPlugin plugin = new XlsxDmnPlugin();
        plugin.setResourceSuffix(".dmn");

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("resourceSuffix must end with .xlsx");
    }

    @Test
    void rejectsAnUnknownOrStaticDefaultLayout() {
        XlsxDmnPlugin plugin = new XlsxDmnPlugin();
        plugin.setLayout("grid");
        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .hasMessageContaining("layout must be simple or advanced, not 'grid'");

        plugin.setLayout("static");
        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .hasMessageContaining("cannot be static");
    }

    @Test
    void rejectsANonPositiveWorkbookLimit() {
        XlsxDmnPlugin plugin = new XlsxDmnPlugin();
        assertThat(plugin.getMaxWorkbookBytes()).isEqualTo(10L * 1024 * 1024);
        plugin.setMaxWorkbookBytes(0);

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxWorkbookBytes must be positive, not 0");
    }

    @Test
    void generatedNamesFollowTheSuffix() {
        assertThat(XlsxDeployer.dmnResourceName("rules/discount.dmn.xlsx")).isEqualTo("rules/discount.dmn");
        assertThat(XlsxDeployer.dmnResourceName("discount.xlsx")).isEqualTo("discount.dmn");
        assertThat(XlsxDeployer.dmnResourceName("Discount.DMN.XLSX")).isEqualTo("Discount.DMN");
    }
}
