/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Fluxnova 7's Configuration API (3.0.0+) has no Operaton equivalent and no verified family (AI plugins, the
 * testing family, fluxnova-bpm-junit5/-assert) references it: {@code foreign-references.txt} has no
 * {@code ConfigurationService}/{@code Configuration}/{@code *ConfigurationCmd} entry (confirmed below by reading the
 * file, not merely asserted). The decision (Task 3 Step 6) is that the whole API exists — {@code
 * ProcessEngine#getConfigurationService()} and {@code ProcessEngineConfiguration#getConfigurationService()} both
 * return a non-null {@code ConfigurationService} facade ({@code ConfigurationServiceImpl}) — but every method of
 * that facade throws {@code NotImplemented}, since Operaton has no Configuration API to adapt onto.
 */
class ConfigurationServiceIsExposedOrExceptedTest {

    private ProcessEngine engine;

    @AfterEach
    void close() {
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    void noVerifiedFamilyReferencesTheConfigurationApi() throws IOException {
        List<String> referencingLines =
                Files.readAllLines(Path.of("..", "foreign-references.txt"), StandardCharsets.UTF_8).stream()
                        .filter(line -> line.contains("ConfigurationService")
                                || line.contains("ConfigurationCmd")
                                || line.contains(".configuration.Configuration")
                                || line.contains("ConfigurationEntity")
                                || line.contains("ConfigurationManager"))
                        .toList();

        assertThat(referencingLines)
                .as("foreign-references.txt entries naming the Configuration API")
                .isEmpty();
    }

    @Test
    void processEngineGetConfigurationServiceReturnsAFacadeWhoseMembersThrowNotImplemented() {
        engine = BridgeEngines.withBridge("configuration-service", Map.of());
        org.finos.fluxnova.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);

        org.finos.fluxnova.bpm.engine.ConfigurationService configurationService = foreign.getConfigurationService();

        assertThat(configurationService).isNotNull();
        assertEveryMemberThrowsNotImplemented(configurationService);
    }

    @Test
    void processEngineConfigurationGetConfigurationServiceReturnsAFacadeWhoseMembersThrowNotImplemented() {
        engine = BridgeEngines.withBridge("configuration-service-config", Map.of());
        org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign =
                org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(
                        (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                                engine.getProcessEngineConfiguration());

        org.finos.fluxnova.bpm.engine.ConfigurationService configurationService = foreign.getConfigurationService();

        assertThat(configurationService).isNotNull();
        assertEveryMemberThrowsNotImplemented(configurationService);
    }

    private static void assertEveryMemberThrowsNotImplemented(
            org.finos.fluxnova.bpm.engine.ConfigurationService configurationService) {
        assertThatThrownBy(() -> configurationService.createConfiguration("key", "name", "value"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("createConfiguration");

        assertThatThrownBy(() -> configurationService.getConfiguration("key"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("getConfiguration");

        assertThatThrownBy(() -> configurationService.getConfigurations("key", false))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("getConfigurations");

        assertThatThrownBy(() -> configurationService.updateConfiguration("key", "value"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("updateConfiguration");

        assertThatThrownBy(() -> configurationService.deleteConfiguration("key"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("deleteConfiguration");
    }
}
