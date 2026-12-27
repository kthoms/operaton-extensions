/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring.boot;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Gives every {@link FluxnovaBridgePlugin} bean the application's Fluxnova 7 {@code ProcessEnginePlugin} beans: the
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
        if (bean instanceof FluxnovaBridgePlugin bridge) {
            if (beanFactory == null) {
                throw new IllegalStateException(
                        "Fluxnova 7 bridge: no bean factory to look up the Fluxnova 7 plugin beans for " + beanName);
            }
            List<org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin> plugins =
                    new ArrayList<>(bridge.getForeignPlugins());
            beanFactory
                    .getBeanProvider(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin.class)
                    .orderedStream()
                    .forEach(plugins::add);
            bridge.setForeignPlugins(plugins);
        }
        return bean;
    }
}
