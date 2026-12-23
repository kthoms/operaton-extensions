/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/** The string variable limit (CFG-9): at the limit a string, one character over it a JSON object value. */
class LongTextTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static ProcessEngineConfigurationImpl configuration() {
        return (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration();
    }

    @Test
    void aTextAtTheLimitStaysAString() {
        String text = "x".repeat(2000);
        assertThat(LongText.textValue(text, 2000, configuration())).isSameAs(text);
        assertThat(LongText.value(text, 2000, configuration())).isSameAs(text);
    }

    @Test
    void aTextOneCharacterOverTheLimitBecomesAJsonObjectValue() {
        String text = "x".repeat(2001);
        Object value = LongText.textValue(text, 2000, configuration());
        assertThat(value).isInstanceOf(ObjectValue.class);
        ObjectValue object = (ObjectValue) value;
        assertThat(object.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(object.getValue()).isEqualTo(text);
    }

    @Test
    void theLimitIsConfigurable() {
        assertThat(LongText.textValue("abc", 3, configuration())).isEqualTo("abc");
        assertThat(LongText.textValue("abcd", 3, configuration())).isInstanceOf(ObjectValue.class);
        assertThat(LongText.textValue("x".repeat(4000), 4000, configuration())).isInstanceOf(String.class);
    }

    @Test
    void nonTextValuesAndNullPassThrough() {
        assertThat(LongText.value(42, 1, configuration())).isEqualTo(42);
        assertThat(LongText.value(null, 1, configuration())).isNull();
        assertThat(LongText.textValue(null, 1, configuration())).isNull();
    }

    @Test
    void withoutAnEngineConfigurationALongTextFailsLoudly() {
        assertThat(LongText.textValue("abc", 3, null)).isEqualTo("abc");
        assertThatThrownBy(() -> LongText.textValue("abcd", 3, null))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("no process engine configuration is active");
    }

    @Test
    void theLimitIsCheckedAtItsEdges() {
        assertThat(LongText.checkLimit(1)).isEqualTo(1);
        assertThat(LongText.checkLimit(4000)).isEqualTo(4000);
        assertThatThrownBy(() -> LongText.checkLimit(0)).hasMessageContaining("between 1 and 4000, was 0");
        assertThatThrownBy(() -> LongText.checkLimit(4001)).hasMessageContaining("between 1 and 4000, was 4001");
    }

    @Test
    void anOperationThatCannotStoreItsResultIsRefusedBeforeTheCall() {
        LongText.requireStorable(configuration(), "load", "the result may be long", 100);
        assertThatThrownBy(() -> LongText.requireStorable(null, "load", "the result may be long", 100))
                .hasMessageContaining("Refused the BigQuery operation 'load' before the call");
    }
}
