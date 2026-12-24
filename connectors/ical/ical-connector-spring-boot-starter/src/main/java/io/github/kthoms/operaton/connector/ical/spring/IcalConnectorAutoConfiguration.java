/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.spring;

import io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.connector.IcalDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the iCalendar connector: the {@link IcalConnectorPlugin} (a process engine plugin, picked up by the
 * Operaton starter), the {@code ical} delegate bean and the {@link IcalService}. Switched off with
 * {@code operaton.extensions.connector.ical.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(IcalConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.ical", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(IcalConnectorProperties.class)
public class IcalConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    IcalConnectorPlugin icalConnectorPlugin(IcalConnectorProperties properties) {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        plugin.setMaxDocumentBytes(properties.getMaxDocumentSize().toBytes());
        plugin.setMaxEvents(properties.getMaxEvents());
        plugin.setMaxOccurrences(properties.getMaxOccurrences());
        plugin.setMaxWindowDays(properties.getMaxWindowDays());
        plugin.setConnectTimeoutMillis(properties.getConnectTimeout().toMillis());
        plugin.setRequestTimeoutMillis(properties.getRequestTimeout().toMillis());
        plugin.setAllowedHosts(String.join(",", properties.getAllowedHosts()));
        plugin.setAllowInsecureHttp(properties.isAllowInsecureHttp());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        plugin.setProdId(properties.getProdId());
        // Spring resolves ${ical} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    @Bean(name = IcalConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = IcalConnectorPlugin.DELEGATE_BEAN)
    IcalDelegate ical(IcalConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    @Bean
    @ConditionalOnMissingBean
    IcalService icalService(IcalConnectorPlugin plugin) {
        return plugin.getService();
    }
}
