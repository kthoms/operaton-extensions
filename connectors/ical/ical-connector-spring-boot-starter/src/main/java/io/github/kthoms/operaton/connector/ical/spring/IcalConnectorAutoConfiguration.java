/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.spring;

import io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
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
        properties.getCalendarSources().forEach((name, source) -> plugin.addCalendarSource(toSource(name, source)));
        // Spring resolves ${ical} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    private static CalendarSource toSource(String name, IcalConnectorProperties.Source source) {
        if (source.getPassword() != null && source.getToken() != null) {
            throw new IcalOperationException(
                    "The calendar source '%s' has both a password and a token".formatted(name));
        }
        return new CalendarSource(
                name,
                source.getUrl(),
                CalendarSource.Auth.parse(source.getAuth()),
                source.getUsername(),
                source.getPassword() != null ? source.getPassword() : source.getToken());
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
