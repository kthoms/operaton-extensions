/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.spring.boot;

import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Gives every {@link CamundaBridgePlugin} bean the application's Camunda 7 {@code ProcessEnginePlugin} beans: the
 * plugin's own list first, then each bean in the context's order; the plugin drops a plugin that is in both (the same
 * object), so it runs once per engine.
 */
public final class ForeignPluginBeans implements BeanPostProcessor, BeanFactoryAware {

    private BeanFactory beanFactory;

    @Override
    public void setBeanFactory(BeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof CamundaBridgePlugin bridge) {
            if (beanFactory == null) {
                throw new IllegalStateException(
                        "Camunda 7 bridge: no bean factory to look up the Camunda 7 plugin beans for " + beanName);
            }
            List<org.camunda.bpm.engine.impl.cfg.ProcessEnginePlugin> plugins =
                    new ArrayList<>(bridge.getForeignPlugins());
            beanFactory
                    .getBeanProvider(org.camunda.bpm.engine.impl.cfg.ProcessEnginePlugin.class)
                    .orderedStream()
                    .forEach(plugins::add);
            bridge.setForeignPlugins(plugins);
        }
        return bean;
    }
}
