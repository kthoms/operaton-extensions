// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions
// authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.spring;

import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.springframework.beans.factory.BeanNameAware;

/** CIB seven's base of Spring plugin beans: remembers its bean name, which is its {@code toString()}, as in CIB seven. */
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
