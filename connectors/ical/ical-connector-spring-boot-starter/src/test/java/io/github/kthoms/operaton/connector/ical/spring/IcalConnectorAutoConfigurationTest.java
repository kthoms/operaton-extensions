/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.calendar.Settings;
import io.github.kthoms.operaton.connector.ical.connector.IcalDelegate;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class IcalConnectorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IcalConnectorAutoConfiguration.class));

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(IcalConnectorPlugin.class);
            assertThat(context.getBean("ical")).isInstanceOf(IcalDelegate.class);
            assertThat(context.getBean(IcalService.class).settings()).isEqualTo(Settings.defaults());
        });
    }

    @Test
    void propertiesAreBoundOntoTheService() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.ical.max-document-size=2MB",
                        "operaton.extensions.connector.ical.max-events=12",
                        "operaton.extensions.connector.ical.max-occurrences=34",
                        "operaton.extensions.connector.ical.max-window-days=56",
                        "operaton.extensions.connector.ical.connect-timeout=3s",
                        "operaton.extensions.connector.ical.request-timeout=45s",
                        "operaton.extensions.connector.ical.allowed-hosts=calendar.example.com,*.cal.example.org",
                        "operaton.extensions.connector.ical.allow-insecure-http=true",
                        "operaton.extensions.connector.ical.string-variable-limit=4000",
                        "operaton.extensions.connector.ical.prod-id=-//Acme//Cal//EN")
                .run(context -> assertThat(context.getBean(IcalService.class).settings())
                        .isEqualTo(new Settings(
                                2L * 1024 * 1024,
                                12,
                                34,
                                56,
                                Duration.ofSeconds(3),
                                Duration.ofSeconds(45),
                                List.of("calendar.example.com", "*.cal.example.org"),
                                true,
                                4000,
                                "-//Acme//Cal//EN")));
    }

    @Test
    void disabledConfiguresNothing() {
        runner.withPropertyValues("operaton.extensions.connector.ical.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(IcalConnectorPlugin.class));
    }

    @Test
    void invalidSettingsStopTheStartupNamingTheSetting() {
        runner.withPropertyValues("operaton.extensions.connector.ical.max-events=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxEvents"));
        runner.withPropertyValues("operaton.extensions.connector.ical.allowed-hosts=https://example.com")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("allowedHosts"));
    }

    @Test
    void aDelegateBeanOfTheApplicationIsKept() {
        runner.withBean("ical", String.class, () -> "mine")
                .run(context -> assertThat(context.getBean("ical")).isEqualTo("mine"));
    }
}
