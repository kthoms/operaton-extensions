/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import org.camunda.bpm.engine.impl.Direction;
import org.camunda.bpm.engine.impl.QueryOrderingProperty;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.impl.persistence.entity.JobManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The state the Camunda 7.24 static initializers of the hand-written types set up, which the bridge's copies must hold
 * too (found by comparing each hand-written type's {@code static {}} in the 7.24 jar with the bridge source: swept
 * types with a non-trivial initializer are {@code JobManager}, {@code ProcessEngineConfigurationImpl} and
 * {@code Permissions}; {@code Permissions} delegates to Operaton's enum, so its values are Operaton's).
 */
class StaticInitializedStateTest {

    record OrderingRow(String field, String property, Direction direction) {}

    static Stream<OrderingRow> orderings() {
        return Stream.of(
                new OrderingRow("JOB_PRIORITY_ORDERING_PROPERTY", "PRIORITY_", Direction.DESCENDING),
                new OrderingRow("JOB_TYPE_ORDERING_PROPERTY", "TYPE_", Direction.DESCENDING),
                new OrderingRow("JOB_DUEDATE_ORDERING_PROPERTY", "DUEDATE_", Direction.ASCENDING));
    }

    @ParameterizedTest
    @MethodSource("orderings")
    void jobManagerOrderingPropertiesCarryTheCamundaDirections(OrderingRow row) throws Exception {
        QueryOrderingProperty property =
                (QueryOrderingProperty) JobManager.class.getField(row.field()).get(null);

        assertThat(property.getQueryProperty().getName()).isEqualTo(row.property());
        assertThat(property.getDirection()).isSameAs(row.direction());
        assertThat(property.getRelation()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void configurationStaticsMatchCamunda() throws Exception {
        assertThat(new int[] {
                    ProcessEngineConfigurationImpl.HISTORYLEVEL_NONE,
                    ProcessEngineConfigurationImpl.HISTORYLEVEL_ACTIVITY,
                    ProcessEngineConfigurationImpl.HISTORYLEVEL_AUDIT,
                    ProcessEngineConfigurationImpl.HISTORYLEVEL_FULL
                })
                .containsExactly(0, 1, 2, 3);
        Field isolation = ProcessEngineConfigurationImpl.class.getDeclaredField("ISOLATION_LEVEL_CONSTANT_NAMES");
        isolation.setAccessible(true);
        assertThat((Map<Object, Object>) isolation.get(null))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(2, "READ_COMMITTED", 1, "READ_UNCOMMITTED", 4, "REPEATABLE_READ", 8, "SERIALIZABLE"));
        Field mappings = ProcessEngineConfigurationImpl.class.getDeclaredField("databaseTypeMappings");
        mappings.setAccessible(true);
        Properties databases = (Properties) mappings.get(null);
        assertThat(databases.getProperty("H2")).isEqualTo("h2");
        assertThat(databases.getProperty("PostgreSQL")).isEqualTo("postgres");
        assertThat(databases.getProperty("Microsoft SQL Server")).isEqualTo("mssql");
        assertThat(databases.getProperty("DB2/AIX64")).isEqualTo("db2");
        assertThat(databases).hasSize(5 + 18);
    }
}
