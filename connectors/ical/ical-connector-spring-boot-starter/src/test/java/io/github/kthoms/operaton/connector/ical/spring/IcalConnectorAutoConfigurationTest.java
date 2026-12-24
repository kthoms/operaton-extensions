/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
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

    @Test
    void calendarSourcesAreBoundWithTheirCredentialsAndHideThemInToString() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.ical.allowed-hosts=calendar.example.com,cal.example.net:8443",
                        "operaton.extensions.connector.ical.calendar-sources.team.url=https://calendar.example.com/team.ics?key=url-s3cr3t",
                        "operaton.extensions.connector.ical.calendar-sources.team.auth=bearer",
                        "operaton.extensions.connector.ical.calendar-sources.team.token=tok-s3cr3t",
                        "operaton.extensions.connector.ical.calendar-sources.work.url=https://cal.example.net:8443/dav/work/",
                        "operaton.extensions.connector.ical.calendar-sources.work.auth=BASIC",
                        "operaton.extensions.connector.ical.calendar-sources.work.username=alice",
                        "operaton.extensions.connector.ical.calendar-sources.work.password=pw-s3cr3t",
                        "operaton.extensions.connector.ical.calendar-sources.open.url=https://calendar.example.com/open.ics")
                .run(context -> {
                    assertThat(context.getBean(IcalService.class).settings().calendarSources())
                            .extracting(
                                    CalendarSource::name,
                                    CalendarSource::url,
                                    CalendarSource::auth,
                                    CalendarSource::username,
                                    CalendarSource::secret)
                            .containsExactlyInAnyOrder(
                                    tuple(
                                            "team",
                                            "https://calendar.example.com/team.ics?key=url-s3cr3t",
                                            CalendarSource.Auth.BEARER,
                                            null,
                                            "tok-s3cr3t"),
                                    tuple(
                                            "work",
                                            "https://cal.example.net:8443/dav/work/",
                                            CalendarSource.Auth.BASIC,
                                            "alice",
                                            "pw-s3cr3t"),
                                    tuple(
                                            "open",
                                            "https://calendar.example.com/open.ics",
                                            CalendarSource.Auth.NONE,
                                            null,
                                            null));
                    IcalConnectorProperties properties = context.getBean(IcalConnectorProperties.class);
                    assertThat(properties.getCalendarSources().toString())
                            .doesNotContain("s3cr3t")
                            .doesNotContain("alice")
                            .doesNotContain("calendar.example.com")
                            .contains("auth=BASIC");
                    assertThat(context.getBean(IcalService.class).settings().toString())
                            .doesNotContain("s3cr3t")
                            .doesNotContain("alice");
                });
    }

    @Test
    void invalidCalendarSourcesStopTheStartupWithoutQuotingSecrets() {
        String prefix = "operaton.extensions.connector.ical.";
        runner.withPropertyValues(
                        prefix + "allowed-hosts=calendar.example.com",
                        prefix + "calendar-sources.team.url=https://other.example.net/x.ics",
                        prefix + "calendar-sources.team.auth=bearer",
                        prefix + "calendar-sources.team.token=tok-s3cr3t")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("calendar source 'team' is not usable")
                        .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                                .doesNotContain("tok-s3cr3t")));
        runner.withPropertyValues(
                        prefix + "allowed-hosts=calendar.example.com",
                        prefix + "calendar-sources.team.url=https://calendar.example.com/x.ics",
                        prefix + "calendar-sources.team.password=pw-s3cr3t")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("has credentials but no auth")
                        .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                                .doesNotContain("pw-s3cr3t")));
        runner.withPropertyValues(
                        prefix + "allowed-hosts=calendar.example.com",
                        prefix + "calendar-sources.team.url=https://calendar.example.com/x.ics",
                        prefix + "calendar-sources.team.auth=basic",
                        prefix + "calendar-sources.team.username=alice",
                        prefix + "calendar-sources.team.password=pw-s3cr3t",
                        prefix + "calendar-sources.team.token=tok-s3cr3t")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("both a password and a token"));
        runner.withPropertyValues(prefix + "allowed-hosts=*.com")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("too broad"));
    }

    @Test
    void anAllowedHostMayCarryAPort() {
        runner.withPropertyValues("operaton.extensions.connector.ical.allowed-hosts=calendar.example.com:8443")
                .run(context -> assertThat(
                                context.getBean(IcalService.class).settings().allowedHosts())
                        .containsExactly("calendar.example.com:8443"));
    }
}
