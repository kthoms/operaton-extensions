// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.spring;

import org.camunda.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.springframework.beans.factory.BeanNameAware;

/** Camunda 7's base of Spring plugin beans: remembers its bean name, which is its {@code toString()}, as in Camunda 7. */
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
