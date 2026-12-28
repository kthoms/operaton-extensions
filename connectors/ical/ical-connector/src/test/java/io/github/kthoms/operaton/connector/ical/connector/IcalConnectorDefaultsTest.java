/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A configuration that the service refuses (the time zone updater switched on) must fail the call with a clear
 * message, not the loading of the connector class, which the Connect SPI does for every connector of the JVM.
 */
class IcalConnectorDefaultsTest {

    private static final String PROPERTY = "net.fortuna.ical4j.timezone.update.enabled";

    private String before;

    @BeforeEach
    void remember() throws ReflectiveOperationException {
        before = System.getProperty(PROPERTY);
        // the defaults are created once per JVM: start each test without them
        java.lang.reflect.Field field = IcalConnector.class.getDeclaredField("defaults");
        field.setAccessible(true);
        field.set(null, null);
    }

    @AfterEach
    void restore() {
        if (before == null) {
            System.clearProperty(PROPERTY);
        } else {
            System.setProperty(PROPERTY, before);
        }
    }

    @Test
    void aRefusedConfigurationFailsTheUseNotTheClassLoading() {
        System.setProperty(PROPERTY, "true");

        IcalConnector connector = new IcalConnector();

        assertThat(connector.getId()).isEqualTo("ical");
        assertThatThrownBy(connector::service)
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("time zone updater is switched on");
    }

    @Test
    void theDefaultsAreUsedWithoutAnEngineOnceTheConfigurationIsFine() {
        System.clearProperty(PROPERTY);

        IcalConnector connector = new IcalConnector();

        assertThat(connector.service()).isSameAs(connector.service());
    }
}
