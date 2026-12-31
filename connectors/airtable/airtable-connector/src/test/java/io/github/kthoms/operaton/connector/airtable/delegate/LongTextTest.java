/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.delegate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.airtable.AirtableAccountConfig;
import io.github.kthoms.operaton.connector.airtable.AirtableException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * The value chokepoint against an engine without a JSON serializer (no Spin): text up to the
 * string-variable-limit (default 2000, at most 4000) stays a string, longer text fails with an
 * explanation instead of the database error at flush time.
 */
class LongTextTest {

    private static ProcessEngine withoutSpin;

    @BeforeAll
    static void startEngineWithoutSpin() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("airtable-long-text-without-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:airtable-long-text-without-spin;DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("create-drop");
        configuration.setJobExecutorActivate(false);
        withoutSpin = configuration.buildProcessEngine();
    }

    @AfterAll
    static void close() {
        withoutSpin.close();
    }

    private static ProcessEngineConfigurationImpl configuration() {
        return (ProcessEngineConfigurationImpl) withoutSpin.getProcessEngineConfiguration();
    }

    private static final int DEFAULT = AirtableAccountConfig.DEFAULT_STRING_VARIABLE_LIMIT;
    private static final int RAISED = AirtableAccountConfig.MAX_STRING_VARIABLE_LIMIT;

    @Test
    void theDefaultLimitIs2000AndTheLargestAccepted4000() {
        assertThat(DEFAULT).isEqualTo(2000);
        assertThat(RAISED).isEqualTo(4000);
        assertThat(new AirtableAccountConfig().getStringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void textUpToTheLimitAndOtherScalarsStayAsTheyAre() {
        String limit = "x".repeat(DEFAULT);

        assertThat(LongText.value(limit, DEFAULT, configuration())).isSameAs(limit);
        assertThat(LongText.value(42, DEFAULT, configuration())).isEqualTo(42);
        assertThat(LongText.value(true, DEFAULT, configuration())).isEqualTo(true);
        assertThat(LongText.value(null, DEFAULT, configuration())).isNull();
    }

    @Test
    void textOf2000StaysAStringAnd2001NeedsTheJsonSerializer() {
        String atLimit = "x".repeat(2000);
        String longer = "x".repeat(2001);

        assertThat(LongText.value(atLimit, DEFAULT, configuration())).isSameAs(atLimit);
        assertThatThrownBy(() -> LongText.value(longer, DEFAULT, configuration()))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining("a text of 2001 characters (more than 2000, the string-variable-limit)")
                .hasMessageContaining("no serializer for the data format application/json")
                .hasMessageContaining("operaton-engine-plugin-spin");
        assertThatThrownBy(() -> LongText.value(longer, DEFAULT, null))
                .hasMessageContaining("no process engine configuration is active");
    }

    @Test
    void aRaisedLimitOf4000KeepsTextUpTo4000AsAString() {
        String text = "x".repeat(4000);

        assertThat(LongText.value("x".repeat(2001), RAISED, configuration())).isEqualTo("x".repeat(2001));
        assertThat(LongText.value(text, RAISED, configuration())).isSameAs(text);
        assertThatThrownBy(() -> LongText.value("x".repeat(4001), RAISED, configuration()))
                .hasMessageContaining("a text of 4001 characters (more than 4000, the string-variable-limit)");
    }

    @Test
    void mapsAndListsAreRefusedLoudly() {
        assertThatThrownBy(() -> LongText.value(Map.of("a", 1), DEFAULT, configuration()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LongText.value(List.of(1), DEFAULT, configuration()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aWriteWhoseResultMayNotFitIsRefusedBeforeTheCallWithoutAJsonSerializer() {
        assertThatThrownBy(() -> LongText.requireStorable(
                        configuration(), "create", "the result holds a text of 201 characters", 201))
                .isInstanceOf(AirtableException.class)
                .hasMessage("Refused the Airtable operation 'create' before the call: the result holds a text of 201"
                        + " characters, and a failure to store the result after Airtable changed something would make"
                        + " every retry repeat the change, so this operation needs the Spin JSON serializer in the"
                        + " engine. Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, or raise"
                        + " the string-variable-limit to at least 201 (at most 4000).");
        assertThatThrownBy(() -> LongText.requireStorable(null, "create", "reason", 201))
                .hasMessageEndingWith("(no process engine configuration is active)");
    }
}
