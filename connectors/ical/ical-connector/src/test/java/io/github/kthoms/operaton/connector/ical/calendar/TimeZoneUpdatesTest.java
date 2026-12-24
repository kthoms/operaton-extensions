/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** iCal4j's TZURL updater is off, explicitly, and a configuration that switches it on stops the service. */
class TimeZoneUpdatesTest {

    private String before;

    @BeforeEach
    void remember() {
        before = System.getProperty(TimeZoneUpdates.PROPERTY);
    }

    @AfterEach
    void restore() {
        if (before == null) {
            System.clearProperty(TimeZoneUpdates.PROPERTY);
        } else {
            System.setProperty(TimeZoneUpdates.PROPERTY, before);
        }
    }

    @Test
    void theUpdaterIsSwitchedOffExplicitly() {
        System.clearProperty(TimeZoneUpdates.PROPERTY);

        IcalService.withDefaults();

        assertThat(System.getProperty(TimeZoneUpdates.PROPERTY)).isEqualTo("false");
    }

    @Test
    void aConfigurationThatSwitchesTheUpdaterOnStopsTheService() {
        System.setProperty(TimeZoneUpdates.PROPERTY, "true");

        assertThatThrownBy(IcalService::withDefaults)
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("time zone updater is switched on")
                .hasMessageContaining(TimeZoneUpdates.PROPERTY);
    }

    @Test
    void anExplicitFalseIsKept() {
        System.setProperty(TimeZoneUpdates.PROPERTY, "false");

        IcalService.withDefaults();

        assertThat(System.getProperty(TimeZoneUpdates.PROPERTY)).isEqualTo("false");
    }

    /** Records every proxy lookup of the JDK, which every outgoing HTTP connection makes first. */
    private static final class Recording extends java.net.ProxySelector {
        final java.util.List<java.net.URI> lookups = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public java.util.List<java.net.Proxy> select(java.net.URI uri) {
            lookups.add(uri);
            return java.util.List.of(java.net.Proxy.NO_PROXY);
        }

        @Override
        public void connectFailed(java.net.URI uri, java.net.SocketAddress address, java.io.IOException failure) {}
    }

    @Test
    void theProbeSeesAConnectionAttempt() throws Exception {
        java.net.ProxySelector previous = java.net.ProxySelector.getDefault();
        Recording recording = new Recording();
        java.net.ProxySelector.setDefault(recording);
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            assertThatThrownBy(() -> client.send(
                            java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:1/"))
                                    .timeout(java.time.Duration.ofSeconds(2))
                                    .build(),
                            java.net.http.HttpResponse.BodyHandlers.discarding()))
                    .isInstanceOf(java.io.IOException.class);
            assertThat(recording.lookups).isNotEmpty();
        } finally {
            java.net.ProxySelector.setDefault(previous);
        }
    }

    @Test
    void zonesOfTheRegistryAndOfACalendarCauseNoNetworkRequest() {
        java.net.ProxySelector previous = java.net.ProxySelector.getDefault();
        Recording recording = new Recording();
        java.net.ProxySelector.setDefault(recording);
        try {
            System.clearProperty(TimeZoneUpdates.PROPERTY);
            IcalService service = IcalService.withDefaults();
            // a built-in zone with no VTIMEZONE in the calendar, a VTIMEZONE that names a TZURL, and writing an
            // event in a registry zone (the registry copy points at a TZURL too)
            String builtIn = Ics.calendar(Ics.lines(Ics.event("a", "DTSTART;TZID=Europe/Berlin:20260302T090000")));
            String withUrl = Ics.calendar(Ics.lines(
                    "BEGIN:VTIMEZONE",
                    "TZID:Europe/Berlin",
                    "TZURL:http://tz.example.invalid/zones/Europe-Berlin.ics",
                    "BEGIN:STANDARD",
                    "DTSTART:19701025T030000",
                    "TZOFFSETFROM:+0200",
                    "TZOFFSETTO:+0100",
                    "END:STANDARD",
                    "END:VTIMEZONE",
                    Ics.event("b", "DTSTART;TZID=Europe/Berlin:20260302T090000")));

            assertThat(service.parse(Ics.bytes(builtIn), java.time.ZoneOffset.UTC)
                            .events())
                    .hasSize(1);
            assertThat(service.parse(Ics.bytes(withUrl), java.time.ZoneOffset.UTC)
                            .events())
                    .hasSize(1);
            io.github.kthoms.operaton.connector.ical.operation.IcalAction.execute(
                    service,
                    java.util.Map.of(
                            "operation", "CREATE_EVENT",
                            "summary", "Hi",
                            "organizer", "bob@example.com",
                            "start", "2026-03-02T09:00:00",
                            "timeZone", "Europe/Berlin",
                            "duration", "PT1H"),
                    null);
            assertThat(net.fortuna.ical4j.util.Configurator.getProperty(TimeZoneUpdates.PROPERTY))
                    .contains("false");
            assertThat(recording.lookups).isEmpty();
        } finally {
            java.net.ProxySelector.setDefault(previous);
        }
    }
}
