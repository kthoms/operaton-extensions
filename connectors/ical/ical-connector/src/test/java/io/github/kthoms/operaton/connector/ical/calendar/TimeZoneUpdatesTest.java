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
}
