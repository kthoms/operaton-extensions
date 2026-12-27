/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.finos.fluxnova.bpm.engine.impl.Direction;
import org.finos.fluxnova.bpm.engine.impl.QueryOrderingProperty;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.db.sql.DbSqlSessionFactory;
import org.finos.fluxnova.bpm.engine.impl.event.EventType;
import org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The state the Fluxnova 7.24 static initializers of the hand-written types set up, which the bridge's copies must hold
 * too (found by comparing each hand-written type's {@code static {}} in the 7.24 jar with the bridge source: swept
 * types with a non-trivial initializer are {@code JobManager}, {@code ProcessEngineConfigurationImpl} and
 * {@code Permissions}; {@code Permissions} delegates to Operaton's enum, so its values are Operaton's). Task 8 added
 * {@code EventType} (four named instances), {@code HistoryLevel} (four levels) and {@code DbSqlSessionFactory} (the SQL
 * fragment maps), compared the same way.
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
    void jobManagerOrderingPropertiesCarryTheFluxnovaDirections(OrderingRow row) throws Exception {
        QueryOrderingProperty property =
                (QueryOrderingProperty) JobManager.class.getField(row.field()).get(null);

        assertThat(property.getQueryProperty().getName()).isEqualTo(row.property());
        assertThat(property.getDirection()).isSameAs(row.direction());
        assertThat(property.getRelation()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void configurationStaticsMatchFluxnova() throws Exception {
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

    @Test
    void eventTypeConstantsCarryFluxnovasNames() {
        assertThat(EventType.MESSAGE.name()).isEqualTo("message");
        assertThat(EventType.SIGNAL.name()).isEqualTo("signal");
        assertThat(EventType.COMPENSATE.name()).isEqualTo("compensate");
        assertThat(EventType.CONDITONAL.name()).isEqualTo("conditional");
    }

    @Test
    void historyLevelConstantsCarryFluxnovasIdsAndNames() {
        assertThat(new Object[] {
                    HistoryLevel.HISTORY_LEVEL_NONE.getId(), HistoryLevel.HISTORY_LEVEL_NONE.getName(),
                    HistoryLevel.HISTORY_LEVEL_ACTIVITY.getId(), HistoryLevel.HISTORY_LEVEL_ACTIVITY.getName(),
                    HistoryLevel.HISTORY_LEVEL_AUDIT.getId(), HistoryLevel.HISTORY_LEVEL_AUDIT.getName(),
                    HistoryLevel.HISTORY_LEVEL_FULL.getId(), HistoryLevel.HISTORY_LEVEL_FULL.getName()
                })
                .containsExactly(0, "none", 1, "activity", 2, "audit", 3, "full");
    }

    /**
     * The values of Fluxnova 7.24's four fragment maps for the six databases it has (read from the 7.24 jar with
     * {@code fluxnova-engine-7.24.0}); Operaton's maps hold the same for those keys (and more for MariaDB).
     */
    @Test
    void sqlFragmentMapsHoldFluxnovasValuesForFluxnovasDatabases() {
        assertThat(new TreeMap<>(DbSqlSessionFactory.databaseSpecificTrueConstant))
                .containsAllEntriesOf(Map.of(
                        "db2", "1", "h2", "true", "mssql", "1", "mysql", "1", "oracle", "1", "postgres", "true"));
        assertThat(new TreeMap<>(DbSqlSessionFactory.databaseSpecificFalseConstant))
                .containsAllEntriesOf(Map.of(
                        "db2", "0", "h2", "false", "mssql", "0", "mysql", "0", "oracle", "0", "postgres", "false"));
        assertThat(new TreeMap<>(DbSqlSessionFactory.databaseSpecificBitAnd2))
                .containsAllEntriesOf(Map.of(
                        "db2",
                        ", CAST(",
                        "h2",
                        ",CAST(",
                        "mssql",
                        " &",
                        "mysql",
                        " & ",
                        "oracle",
                        ",",
                        "postgres",
                        " & "));
        assertThat(new TreeMap<>(DbSqlSessionFactory.databaseSpecificBitAnd3))
                .containsAllEntriesOf(Map.of(
                        "db2",
                        " AS Integer))",
                        "h2",
                        " AS BIGINT))",
                        "mssql",
                        "",
                        "mysql",
                        "",
                        "oracle",
                        ")",
                        "postgres",
                        ""));
    }

    @Test
    void aSqlFragmentWriteOfTheValueItHasIsAcceptedAndAnyOtherFailsNamingBothValues() {
        assertThat(DbSqlSessionFactory.databaseSpecificTrueConstant.put("h2", "true"))
                .isEqualTo("true");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> DbSqlSessionFactory.databaseSpecificTrueConstant.put("h2", "1"))
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: DbSqlSessionFactory#databaseSpecificTrueConstant"
                        + ".put(\"h2\", \"1\"): Operaton's value is \"true\"");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> DbSqlSessionFactory.databaseSpecificFalseConstant.put("noSuchDatabase", "x"))
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("Operaton's value is unset");
        assertThat(DbSqlSessionFactory.databaseSpecificTrueConstant.get("h2")).isEqualTo("true");
    }

    @Test
    void writesThroughNestedAndRemovingOperationsOfAFragmentMapAreAsLoudAsPuts() {
        Map<String, Map<String, String>> constants = DbSqlSessionFactory.dbSpecificConstants;
        assertThat(constants.get("h2")).containsEntry("constant_for_update", "for update");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> constants.get("h2").put("constant_for_update", "1"))
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: DbSqlSessionFactory#dbSpecificConstants[\"h2\"]"
                        + ".put(\"constant_for_update\", \"1\"): Operaton's value is \"for update\"");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> DbSqlSessionFactory.databaseSpecificTrueConstant.remove("h2"))
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: DbSqlSessionFactory#databaseSpecificTrueConstant"
                        + ".remove(\"h2\"): the map is a read-only view of Operaton's");
        org.assertj.core.api.Assertions.assertThatThrownBy(DbSqlSessionFactory.databaseSpecificTrueConstant::clear)
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: DbSqlSessionFactory#databaseSpecificTrueConstant"
                        + ".clear(): the map is a read-only view of Operaton's");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> {
                    var iterator = DbSqlSessionFactory.databaseSpecificTrueConstant
                            .entrySet()
                            .iterator();
                    iterator.next();
                    iterator.remove();
                })
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("databaseSpecificTrueConstant.iterator.remove()");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> DbSqlSessionFactory.databaseSpecificTrueConstant
                        .entrySet()
                        .iterator()
                        .next()
                        .setValue("x"))
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("databaseSpecificTrueConstant.entry.setValue(\"x\")");
    }
}
