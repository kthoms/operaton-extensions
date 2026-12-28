// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.spring.boot.starter.util;

import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.ProcessEngineImpl;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.finos.fluxnova.bpm.engine.spring.SpringProcessEnginePlugin;

/**
 * Fluxnova 7's base of Spring Boot plugin beans: each callback is passed on to its Spring-typed overload when the
 * configuration is a Spring configuration (the bridge's view of the Operaton starter's one is) and the engine a
 * {@code ProcessEngineImpl}, and is skipped otherwise, as in Fluxnova 7. The Spring-typed overloads do nothing until a
 * subclass overrides them. A bean of this class is added to the bridge plugin by the bridge's starter.
 */
public class SpringBootProcessEnginePlugin extends SpringProcessEnginePlugin {

    public SpringBootProcessEnginePlugin() {
        super();
    }

    public void preInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
        if (processEngineConfiguration instanceof SpringProcessEngineConfiguration spring) {
            preInit(spring);
        }
    }

    public void postInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
        if (processEngineConfiguration instanceof SpringProcessEngineConfiguration spring) {
            postInit(spring);
        }
    }

    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (processEngine instanceof ProcessEngineImpl engine) {
            postProcessEngineBuild(engine);
        }
    }

    /** Does nothing (the Fluxnova 7 default); subclasses override it. */
    public void preInit(SpringProcessEngineConfiguration processEngineConfiguration) {}

    /** Does nothing (the Fluxnova 7 default); subclasses override it. */
    public void postInit(SpringProcessEngineConfiguration processEngineConfiguration) {}

    /** Does nothing (the Fluxnova 7 default); subclasses override it. */
    public void postProcessEngineBuild(ProcessEngineImpl processEngine) {}
}
