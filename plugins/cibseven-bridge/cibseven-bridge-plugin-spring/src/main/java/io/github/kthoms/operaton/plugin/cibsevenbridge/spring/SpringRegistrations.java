/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.spring;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.cibseven.bpm.engine.spring.bridge.SpringProcessEngineConfigurationFacade;

/**
 * The bridge mappings of this module, run by the core's registration when this module is on the classpath: an
 * Operaton Spring configuration converts to its CIB seven view (more specific than the core's
 * {@code ProcessEngineConfigurationImpl} facade, so it is what CIB seven code receives for any configuration slot), a
 * CIB seven Spring configuration to the Operaton one behind it.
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
