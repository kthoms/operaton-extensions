/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Properties;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.junit.jupiter.api.Test;

/**
 * The state the CIB seven 2.2.0 static initializers of the hand-written types set up, which the bridge's copies must
 * hold too (found by comparing each hand-written type's {@code static {}} in the 2.2.0 jar with the bridge source: the
 * swept types with a non-trivial initializer are {@code ProcessEngineConfigurationImpl} and {@code Permissions}, the
 * latter delegating to Operaton's enum; unlike Camunda 7.24 the database mappings include MariaDB).
 */
class StaticInitializedStateTest {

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
        assertThat(databases.getProperty("MariaDB")).isEqualTo("mariadb");
        assertThat(databases).hasSize(6 + 18);
    }
}
