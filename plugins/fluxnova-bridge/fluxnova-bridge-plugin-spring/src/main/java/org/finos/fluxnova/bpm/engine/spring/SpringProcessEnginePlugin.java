// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.spring;

import org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.springframework.beans.factory.BeanNameAware;

/** Fluxnova 7's base of Spring plugin beans: remembers its bean name, which is its {@code toString()}, as in Fluxnova 7. */
public class SpringProcessEnginePlugin extends AbstractProcessEnginePlugin implements BeanNameAware {

    protected String beanName;

    public SpringProcessEnginePlugin() {
        super();
    }

    public void setBeanName(String name) {
        this.beanName = name;
    }

    public String toString() {
        return beanName;
    }
}
