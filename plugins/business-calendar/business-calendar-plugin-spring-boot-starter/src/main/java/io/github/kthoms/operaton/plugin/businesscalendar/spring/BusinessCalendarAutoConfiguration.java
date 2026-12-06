/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar.spring;

import io.github.kthoms.operaton.plugin.businesscalendar.BusinessCalendarPlugin;
import io.github.kthoms.operaton.plugin.businesscalendar.CalendarSettings;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link BusinessCalendarPlugin} as a bean; the Operaton Spring Boot starter adds every
 * {@code ProcessEnginePlugin} bean to the engine. Without a configured calendar, or with an invalid one, the engine
 * fails to start; set {@code operaton.extensions.plugin.business-calendar.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(BusinessCalendarPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.business-calendar",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(BusinessCalendarProperties.class)
public class BusinessCalendarAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public BusinessCalendarPlugin businessCalendarPlugin(BusinessCalendarProperties properties) {
        BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
        plugin.setDefaultCalendar(properties.getDefaultCalendar());
        properties.getCalendars().forEach((name, calendar) -> {
            CalendarSettings settings = new CalendarSettings();
            settings.setTimeZone(calendar.getTimeZone());
            settings.setWorkingHours(calendar.getWorkingHours());
            settings.setHolidays(calendar.getHolidays());
            settings.setHolidayFiles(calendar.getHolidayFiles());
            plugin.addCalendar(settings.toCalendar(name));
        });
        return plugin;
    }
}
