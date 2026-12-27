/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Fluxnova 7's Configuration API (3.0.0+) has no Operaton equivalent and no verified family (AI plugins, the
 * testing family, fluxnova-bpm-junit5/-assert) references it: {@code foreign-references.txt} has no
 * {@code ConfigurationService}/{@code Configuration} entry. The decision (research report, Task 2) was to except
 * the whole API at its one entry point: {@code ProcessEngine#getConfigurationService()} and
 * {@code ProcessEngineConfiguration#getConfigurationService()} both throw immediately, rather than returning a
 * live {@code ConfigurationService} instance whose individual members would each need their own exception.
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
    void processEngineGetConfigurationServiceThrowsNotImplemented() {
        engine = BridgeEngines.withBridge("configuration-service", Map.of());
        org.finos.fluxnova.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);

        assertThatThrownBy(foreign::getConfigurationService)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("getConfigurationService");
    }

    @Test
    void processEngineConfigurationGetConfigurationServiceThrowsNotImplemented() {
        engine = BridgeEngines.withBridge("configuration-service-config", Map.of());
        org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign =
                org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(
                        (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());

        assertThatThrownBy(foreign::getConfigurationService)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova")
                .hasMessageContaining("getConfigurationService");
    }
}
