/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical;

import static io.github.kthoms.operaton.connector.ical.calendar.Ics.calendar;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The plugin subclass of the README for a shared engine ({@code bpm-platform.xml} registers it by class name, with no
 * properties): it reads the host list and the credentials of a calendar source from the environment. The environment
 * is a map here because a test cannot set environment variables; the subclass of the README calls
 * {@code System.getenv}.
 */
class EnvPluginEngineTest {

    /** Stands in for {@code System.getenv}. */
    static final Map<String, String> ENV = new java.util.concurrent.ConcurrentHashMap<>();

    /** The class of the README, registered by name and without properties; only the lookup differs. */
    public static final class EnvIcalConnectorPlugin extends IcalConnectorPlugin {
        public EnvIcalConnectorPlugin() {
            setAllowedHosts(ENV.get("ICAL_ALLOWED_HOSTS"));
            setAllowInsecureHttp(Boolean.parseBoolean(ENV.get("ICAL_ALLOW_INSECURE_HTTP")));
            addCalendarSource(new CalendarSource(
                    "team", ENV.get("ICAL_TEAM_URL"), CalendarSource.Auth.BEARER, null, ENV.get("ICAL_TEAM_TOKEN")));
        }
    }

    static final WireMockServer SERVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final IcalConnectorPlugin PLUGIN;

    static {
        SERVER.start();
        ENV.put("ICAL_ALLOWED_HOSTS", "127.0.0.1:" + SERVER.port());
        // loopback only: the connector refuses credentials over http to any other host
        ENV.put("ICAL_ALLOW_INSECURE_HTTP", "true");
        ENV.put("ICAL_TEAM_URL", "http://127.0.0.1:" + SERVER.port() + "/dav/team.ics");
        ENV.put("ICAL_TEAM_TOKEN", "env-s3cr3t-token");
        PLUGIN = new EnvIcalConnectorPlugin();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @Test
    @Deployment(resources = "bpmn/source-connector.bpmn")
    void aSubclassThatReadsItsSourceFromTheEnvironmentWorksWithoutAnyProperty() {
        SERVER.stubFor(WireMock.get(WireMock.urlEqualTo("/dav/team.ics"))
                .withHeader("Authorization", WireMock.equalTo("Bearer env-s3cr3t-token"))
                .willReturn(WireMock.aResponse()
                        .withBody(calendar(
                                lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z"))))));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("source-connector");

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "eventCount"))
                .isEqualTo(1);
        assertThat(PLUGIN.getService().settings().calendarSource("team").toString())
                .doesNotContain("env-s3cr3t-token");
    }

    @Test
    void aMissingEnvironmentVariableStopsTheStartInsteadOfLeavingTheSourceOut() {
        Map<String, String> saved = Map.copyOf(ENV);
        try {
            ENV.remove("ICAL_TEAM_TOKEN");
            assertThatThrownBy(EnvIcalConnectorPlugin::new)
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("needs a token");
        } finally {
            ENV.putAll(saved);
        }
    }
}
