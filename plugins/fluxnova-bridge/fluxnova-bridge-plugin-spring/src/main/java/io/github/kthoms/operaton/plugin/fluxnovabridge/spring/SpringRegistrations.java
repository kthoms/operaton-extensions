/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.finos.fluxnova.bpm.engine.spring.bridge.SpringProcessEngineConfigurationFacade;

/**
 * The bridge mappings of this module, run by the core's registration when this module is on the classpath: an
 * Operaton Spring configuration converts to its Fluxnova 7 view (more specific than the core's
 * {@code ProcessEngineConfigurationImpl} facade, so it is what Fluxnova 7 code receives for any configuration slot), a
 * Fluxnova 7 Spring configuration to the Operaton one behind it.
 */
public final class SpringRegistrations {

    private SpringRegistrations() {}

    /** Called once, by the core's registration. */
    public static void registerAll() {
        Bridge.register(
                SpringProcessEngineConfiguration.class,
                org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration.class,
                o -> new SpringProcessEngineConfigurationFacade(
                        (org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration) o),
                f -> ProcessEngineConfigurationImpl.operatonOf((ProcessEngineConfigurationImpl) f));
    }
}
