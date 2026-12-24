/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical;

import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.Ics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The plugin's configuration: the settings reach the connector of their own engine (two engines in one JVM share the
 * one connector instance of the Connect SPI), validation at startup, the freeze.
 */
class PluginConfigurationTest {

    private static final List<Consumer<IcalConnectorPlugin>> SETTERS = List.of(
            p -> p.setMaxDocumentBytes(1),
            p -> p.setMaxEvents(1),
            p -> p.setMaxOccurrences(1),
            p -> p.setMaxWindowDays(1),
            p -> p.setConnectTimeoutMillis(1),
            p -> p.setRequestTimeoutMillis(1),
            p -> p.setAllowedHosts("example.com"),
            p -> p.setAllowInsecureHttp(true),
            p -> p.setStringVariableLimit(1),
            p -> p.setProdId("-//x//y//EN"),
            p -> p.setCalendarSources("late.url=https://example.com/late.ics"),
            p -> p.addCalendarSource(new CalendarSource("later", "https://example.com/l.ics", null, null, null)),
            p -> p.setRegisterDelegateBean(false));

    private static final String THREE_DAYS = Ics.calendar(
            lines(event("e", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "RRULE:FREQ=DAILY;COUNT=3")));

    private static ProcessEngine strict;
    private static ProcessEngine lenient;
    private static ProcessEngine withoutPlugin;

    private static ProcessEngine build(String name, IcalConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setBeans(new HashMap<>());
        configuration.setProcessEnginePlugins(
                plugin == null
                        ? List.of(new ConnectProcessEnginePlugin())
                        : List.of(new ConnectProcessEnginePlugin(), plugin));
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/expand-connector.bpmn")
                .deploy();
        return engine;
    }

    @BeforeAll
    static void startEngines() {
        IcalConnectorPlugin small = new IcalConnectorPlugin();
        small.setMaxOccurrences(2);
        IcalConnectorPlugin big = new IcalConnectorPlugin();
        big.setMaxOccurrences(1000);
        // the lenient engine starts last
        strict = build("ical-strict", small);
        lenient = build("ical-lenient", big);
        withoutPlugin = build("ical-plain", null);
    }

    @AfterAll
    static void stopEngines() {
        strict.close();
        lenient.close();
        withoutPlugin.close();
    }

    private static void start(ProcessEngine engine) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "expand-connector",
                        Variables.putValueTyped(
                                "invite",
                                Variables.fileValue("c.ics")
                                        .file(THREE_DAYS.getBytes(StandardCharsets.UTF_8))
                                        .create()));
    }

    @Test
    void everyEngineAppliesTheSettingsOfItsOwnPlugin() {
        assertThatThrownBy(() -> start(strict))
                .isInstanceOf(ConnectorRequestException.class)
                .hasStackTraceContaining("more than 2 occurrences in the window (maxOccurrences)");
        start(lenient);
        // and again, in the other order
        assertThatThrownBy(() -> start(strict)).isInstanceOf(ConnectorRequestException.class);
        start(lenient);
    }

    @Test
    void anEngineWithoutThePluginUsesTheDefaultSettings() {
        assertThatCode(() -> start(withoutPlugin)).doesNotThrowAnyException();
    }

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            IcalConnectorPlugin plugin = new IcalConnectorPlugin();
            plugin.getService();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin))
                    .as("setter #%d after getService()", i)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("configuration is frozen after the engine started");
        }
    }

    @Test
    void everySetterThrowsAfterTheDelegateWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            IcalConnectorPlugin plugin = new IcalConnectorPlugin();
            plugin.getDelegate();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void invalidSettingsFailWhenTheServiceIsCreatedAndLeaveThePluginConfigurable() {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        plugin.setMaxEvents(0);
        assertThatThrownBy(plugin::getService)
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("maxEvents must be between 1 and 1000000, was 0");

        plugin.setMaxEvents(5);
        assertThat(plugin.getService().settings().maxEvents()).isEqualTo(5);
    }

    @Test
    void everyInvalidSettingIsRefusedWithItsName() {
        List<Consumer<IcalConnectorPlugin>> invalid = List.of(
                p -> p.setMaxDocumentBytes(0),
                p -> p.setMaxOccurrences(0),
                p -> p.setMaxWindowDays(36601),
                p -> p.setConnectTimeoutMillis(0),
                p -> p.setRequestTimeoutMillis(600_001),
                p -> p.setAllowedHosts("https://example.com"),
                p -> p.setAllowedHosts("exa*mple.com"),
                p -> p.setAllowedHosts("a.example.com,,b.example.com"),
                p -> p.setAllowedHosts("example.com:0"),
                p -> p.setAllowedHosts("example.com:65536"),
                p -> p.setAllowedHosts("example.com:http"),
                p -> p.setAllowedHosts("example.com:"),
                p -> p.setAllowedHosts("*.com"),
                p -> p.setAllowedHosts("*.example"),
                p -> p.setAllowedHosts("*.com:8443"),
                p -> p.setCalendarSources("x.url=https://not-allowed.example.net/x.ics"),
                p -> p.setCalendarSources("x.url=https://example.com:8443/x.ics"),
                p -> p.setCalendarSources("x.url=https://example.com/x.ics\nx.password=pw"),
                p -> p.setCalendarSources("x.url=https://example.com/x.ics\nx.auth=basic\nx.password=pw"),
                p -> p.setCalendarSources("x.url=https://example.com/x.ics\nx.auth=bearer"),
                p -> p.setCalendarSources(
                        "x.url=https://example.com/x.ics\nx.auth=basic\nx.username=u\nx.password=p\nx.token=t"),
                p -> p.setCalendarSources("x.url=https://example.com/x.ics\nx.colour=red"),
                p -> p.setCalendarSources("x.url=https://example.com/x.ics\nx.auth=digest"),
                p -> p.setCalendarSources("url=https://example.com/x.ics"),
                p -> p.setCalendarSources("bad name.url=https://example.com/x.ics"),
                p -> p.setCalendarSources("x.auth=none"),
                p -> p.setCalendarSources("x.url=ftp://example.com/x.ics"),
                p -> p.setCalendarSources("x.url=https://user:pw@example.com/x.ics"),
                p -> p.setStringVariableLimit(4001),
                p -> p.setProdId(" "));
        for (int i = 0; i < invalid.size(); i++) {
            IcalConnectorPlugin plugin = new IcalConnectorPlugin();
            plugin.setAllowedHosts("example.com");
            Consumer<IcalConnectorPlugin> setting = invalid.get(i);
            assertThatThrownBy(() -> {
                        setting.accept(plugin);
                        plugin.getService();
                    })
                    .as("invalid setting #%d", i)
                    .isInstanceOf(IcalOperationException.class);
        }
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreeze() {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        plugin.setMaxDocumentBytes(1000);
        plugin.setMaxEvents(7);
        plugin.setMaxOccurrences(8);
        plugin.setMaxWindowDays(9);
        plugin.setConnectTimeoutMillis(1500);
        plugin.setRequestTimeoutMillis(2500);
        plugin.setAllowedHosts(" Calendar.Example.com , *.cal.example.org , cal.example.net:8443, *.example.net:9443");
        plugin.setAllowInsecureHttp(true);
        plugin.setStringVariableLimit(4000);
        plugin.setProdId("-//Acme//Cal//EN");

        var settings = plugin.getService().settings();
        assertThat(settings.maxDocumentBytes()).isEqualTo(1000);
        assertThat(settings.maxEvents()).isEqualTo(7);
        assertThat(settings.maxOccurrences()).isEqualTo(8);
        assertThat(settings.maxWindowDays()).isEqualTo(9);
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofMillis(1500));
        assertThat(settings.requestTimeout()).isEqualTo(Duration.ofMillis(2500));
        assertThat(settings.allowedHosts())
                .containsExactly(
                        "calendar.example.com", "*.cal.example.org", "cal.example.net:8443", "*.example.net:9443");
        assertThat(settings.allowInsecureHttp()).isTrue();
        assertThat(settings.stringVariableLimit()).isEqualTo(4000);
        assertThat(settings.prodId()).isEqualTo("-//Acme//Cal//EN");
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        var settings = new IcalConnectorPlugin().getService().settings();

        assertThat(settings.maxDocumentBytes()).isEqualTo(5L * 1024 * 1024);
        assertThat(settings.maxEvents()).isEqualTo(5000);
        assertThat(settings.maxOccurrences()).isEqualTo(5000);
        assertThat(settings.maxWindowDays()).isEqualTo(3660);
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(settings.requestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.allowedHosts()).isEmpty();
        assertThat(settings.allowInsecureHttp()).isFalse();
        assertThat(settings.stringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void calendarSourcesAreConfiguredByTextAndByObjectAndHideTheirSecrets() {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        plugin.setAllowedHosts("calendar.example.com, cal.example.net:8443");
        plugin.setCalendarSources("""
                team.url=https://calendar.example.com/team.ics?token=url-s3cr3t
                team.auth=bearer
                team.token=tok-s3cr3t
                # a CalDAV collection with basic auth
                work.url=https://cal.example.net:8443/dav/work/
                work.auth=basic
                work.username=alice
                work.password=pw-s3cr3t
                """);
        plugin.addCalendarSource(new CalendarSource("open", "https://calendar.example.com/open.ics", null, null, null));

        var sources = plugin.getService().settings().calendarSources();

        assertThat(sources)
                .extracting(
                        CalendarSource::name, CalendarSource::auth, CalendarSource::username, CalendarSource::secret)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("team", CalendarSource.Auth.BEARER, null, "tok-s3cr3t"),
                        org.assertj.core.groups.Tuple.tuple("work", CalendarSource.Auth.BASIC, "alice", "pw-s3cr3t"),
                        org.assertj.core.groups.Tuple.tuple("open", CalendarSource.Auth.NONE, null, null));
        assertThat(sources.toString() + plugin.getService().settings())
                .doesNotContain("s3cr3t")
                .doesNotContain("alice")
                .doesNotContain("/dav/work")
                .contains("team")
                .contains("calendar.example.com");
    }

    @Test
    void aSourceNameIsConfiguredOnlyOnce() {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        plugin.setAllowedHosts("example.com");
        plugin.addCalendarSource(new CalendarSource("a", "https://example.com/a.ics", null, null, null));

        assertThatThrownBy(() -> plugin.addCalendarSource(
                        new CalendarSource("a", "https://example.com/b.ics", null, null, null)))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("configured twice");
    }

    @Test
    void aMalformedSourcesTextNeverQuotesItsValues() {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();

        assertThatThrownBy(() -> plugin.setCalendarSources("x.url=https://example.com/\\uZZZZ-s3cr3t"))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("s3cr3t"));
        assertThatThrownBy(() -> plugin.setCalendarSources("x.url=https://example.com/a\nx.passw0rd=hunter2"))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("x.passw0rd")
                .hasMessageNotContaining("hunter2");
    }
}
