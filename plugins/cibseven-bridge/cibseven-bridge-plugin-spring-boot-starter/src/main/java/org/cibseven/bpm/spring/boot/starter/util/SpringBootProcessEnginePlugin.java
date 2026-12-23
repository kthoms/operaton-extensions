// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions
// authors.
// HAND-WRITTEN
package org.cibseven.bpm.spring.boot.starter.util;

import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.ProcessEngineImpl;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.cibseven.bpm.engine.spring.SpringProcessEnginePlugin;

/**
 * CIB seven's base of Spring Boot plugin beans: each callback is passed on to its Spring-typed overload when the
 * configuration is a Spring configuration (the bridge's view of the Operaton starter's one is) and the engine a
 * {@code ProcessEngineImpl}, and is skipped otherwise, as in CIB seven. The Spring-typed overloads do nothing until a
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

    /** Does nothing (the CIB seven default); subclasses override it. */
    public void preInit(SpringProcessEngineConfiguration processEngineConfiguration) {}

    /** Does nothing (the CIB seven default); subclasses override it. */
    public void postInit(SpringProcessEngineConfiguration processEngineConfiguration) {}

    /** Does nothing (the CIB seven default); subclasses override it. */
    public void postProcessEngineBuild(ProcessEngineImpl processEngine) {}
}
