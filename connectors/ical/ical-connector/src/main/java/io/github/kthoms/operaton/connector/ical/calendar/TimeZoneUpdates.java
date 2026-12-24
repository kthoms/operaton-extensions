/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import net.fortuna.ical4j.util.Configurator;

/**
 * Keeps iCal4j's time zone updater off. With {@code net.fortuna.ical4j.timezone.update.enabled=true} (in an
 * {@code ical4j.properties} file or as a system property) iCal4j downloads the definition a VTIMEZONE names in its
 * TZURL, so a calendar from outside could make the engine call any host, past the allowed hosts. The connector
 * refuses to start with the updater on and sets the property to {@code false} explicitly otherwise. Stateless.
 */
final class TimeZoneUpdates {

    static final String PROPERTY = "net.fortuna.ical4j.timezone.update.enabled";

    private TimeZoneUpdates() {}

    /**
     * Makes sure the updater is off.
     *
     * @throws IcalOperationException when the configuration switches it on
     */
    static void requireOff() {
        String configured = Configurator.getProperty(PROPERTY).orElse(null);
        if (configured != null && !configured.trim().equalsIgnoreCase("false")) {
            throw new IcalOperationException(
                    "The iCal4j time zone updater is switched on (%s=%s): a calendar could make the engine download from any host named in a TZURL. Set it to false or remove it"
                            .formatted(PROPERTY, configured));
        }
        if (configured == null) {
            System.setProperty(PROPERTY, "false");
        }
    }
}
