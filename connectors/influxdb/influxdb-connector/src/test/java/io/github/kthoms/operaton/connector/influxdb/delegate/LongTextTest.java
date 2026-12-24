/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.delegate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The string-variable-limit boundary, on an engine without a JSON serializer (Spin is covered by the engine IT). */
class LongTextTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static ProcessEngineConfigurationImpl configuration() {
        return (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration();
    }

    @Test
    void aTextUpToTheLimitStaysAString() {
        assertThat(LongText.textValue("x".repeat(2000), 2000, configuration())).isEqualTo("x".repeat(2000));
        assertThat(LongText.textValue("x".repeat(1), 1, configuration())).isEqualTo("x");
        assertThat(LongText.textValue(null, 2000, configuration())).isNull();
    }

    @Test
    void aTextOneCharacterOverTheLimitNeedsAJsonSerializerAndFailsLoudlyWithoutOne() {
        assertThatThrownBy(() -> LongText.textValue("x".repeat(2001), 2000, configuration()))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("2001 characters")
                .hasMessageContaining("string-variable-limit")
                .hasMessageContaining("operaton-spin-dataformat-json-jackson");
        assertThatThrownBy(() -> LongText.textValue("xx", 1, configuration())).isInstanceOf(InfluxdbException.class);
    }

    @Test
    void scalarsPassAndCollectionsAreRefused() {
        assertThat(LongText.value(5, 2000, configuration())).isEqualTo(5);
        assertThat(LongText.value(true, 2000, configuration())).isEqualTo(true);
        assertThatThrownBy(() -> LongText.value(List.of(), 2000, configuration()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aResultThatMayNotFitIsRefusedBeforeTheCallWhenThereIsNoSerializer() {
        assertThatThrownBy(() -> LongText.requireStorable(
                        configuration(), "influxdb-write", "the result may hold 64 characters"))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("before the call");
    }
}
