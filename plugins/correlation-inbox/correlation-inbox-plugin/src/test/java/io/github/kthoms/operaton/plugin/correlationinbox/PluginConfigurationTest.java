/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/** Startup behaviour: the table, invalid settings, and what the plugin refuses to do. */
class PluginConfigurationTest {

    private static ProcessEngineConfigurationImpl configuration(String jdbcUrl, String schemaUpdate) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("config-" + UUID.randomUUID());
        configuration.setJdbcUrl(jdbcUrl);
        configuration.setDatabaseSchemaUpdate(schemaUpdate);
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("none");
        return configuration;
    }

    private static String url() {
        return "jdbc:h2:mem:config-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    }

    private static boolean tableExists(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("SELECT ID_ FROM " + InboxSettings.TABLE + " WHERE 1 = 0");
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    @Test
    void createsTheTableWhenTheEngineCreatesItsSchema() throws SQLException {
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());

        try (OpenEngine engineOpen = new OpenEngine(configuration.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            assertThat(tableExists(configuration.getDataSource())).isTrue();
            assertThat(new CorrelationInbox(engine).count(InboxQuery.create())).isZero();
        }
    }

    @Test
    void anExistingTableIsReused() {
        String url = url();
        ProcessEngineConfigurationImpl first = configuration(url, "true");
        first.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
        try (OpenEngine engineOpen = new OpenEngine(first.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            new CorrelationInbox(engine)
                    .submit(CorrelationRequest.message("m").messageId("kept").build());

            ProcessEngineConfigurationImpl second = configuration(url, "true");
            second.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
            try (OpenEngine otherOpen = new OpenEngine(second.buildProcessEngine())) {
                ProcessEngine other = otherOpen.engine();
                assertThat(new CorrelationInbox(other).findByMessageId("kept")).isPresent();
            }
        }
    }

    @Test
    void refusesToStartWhenTheTableIsMissingAndSchemaUpdateIsOff() {
        String url = url();
        ProcessEngineConfigurationImpl creator = configuration(url, "true");
        try (OpenEngine engineOpen = new OpenEngine(creator.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            ProcessEngineConfigurationImpl configuration = configuration(url, "false");
            configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());

            assertThatThrownBy(configuration::buildProcessEngine)
                    .isInstanceOf(CorrelationInboxException.class)
                    .hasMessageContaining(InboxSettings.TABLE)
                    .hasMessageContaining("missing or incompatible");
            assertThat(engine.getName()).isNotBlank();
        }
    }

    @Test
    void createTableTrueCreatesItEvenWithSchemaUpdateOff() throws SQLException {
        String url = url();
        ProcessEngineConfigurationImpl creator = configuration(url, "true");
        try (OpenEngine engineOpen = new OpenEngine(creator.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
            plugin.setCreateTable(true);
            ProcessEngineConfigurationImpl configuration = configuration(url, "false");
            configuration.getProcessEnginePlugins().add(plugin);

            try (OpenEngine otherOpen = new OpenEngine(configuration.buildProcessEngine())) {
                ProcessEngine other = otherOpen.engine();
                assertThat(tableExists(configuration.getDataSource())).isTrue();
            }
            assertThat(engine.getName()).isNotBlank();
        }
    }

    @Test
    void createTableFalseRefusesToStartWithoutTheTable() {
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
        plugin.setCreateTable(false);
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        configuration.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("creating it is switched off");
    }

    @Test
    void refusesAnIncompatibleTable() throws SQLException {
        String url = url();
        ProcessEngineConfigurationImpl creator = configuration(url, "true");
        try (OpenEngine engineOpen = new OpenEngine(creator.buildProcessEngine());
                Connection connection = creator.getDataSource().getConnection();
                Statement statement = connection.createStatement()) {
            ProcessEngine engine = engineOpen.engine();
            statement.execute("CREATE TABLE " + InboxSettings.TABLE + " (ID_ VARCHAR(64))");
            ProcessEngineConfigurationImpl configuration = configuration(url, "true");
            configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());

            assertThatThrownBy(configuration::buildProcessEngine)
                    .isInstanceOf(CorrelationInboxException.class)
                    .hasMessageContaining("does not have the columns");
            assertThat(engine.getName()).isNotBlank();
        }
    }

    private static long count(DataSource dataSource, String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                java.sql.ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void execute(DataSource dataSource, String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static final String UNIQUE_INDEX = "OPR_CORRELATION_INBOX_UQ_MSG";

    private static long uniqueIndexes(DataSource dataSource, String schema) throws SQLException {
        return count(
                dataSource,
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_SCHEMA = '" + schema
                        + "' AND TABLE_NAME = 'OPR_CORRELATION_INBOX' AND INDEX_NAME = '" + UNIQUE_INDEX
                        + "' AND INDEX_TYPE_NAME = 'UNIQUE INDEX'");
    }

    @Test
    void honoursTheEnginesSchemaQualifiedTablePrefix() throws SQLException {
        // the engine creates its tables in the connection's current schema; the prefix makes it query "INBOX.ACT_..."
        String url = "jdbc:h2:mem:config-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;INIT=CREATE SCHEMA IF NOT EXISTS INBOX\\;SET SCHEMA INBOX";
        ProcessEngineConfigurationImpl configuration = configuration(url, "true");
        configuration.setDatabaseSchema("INBOX");
        configuration.setDatabaseTablePrefix("INBOX.");
        configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());

        try (OpenEngine engineOpen = new OpenEngine(configuration.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            DataSource dataSource = configuration.getDataSource();
            assertThat(count(
                            dataSource,
                            "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'INBOX'"
                                    + " AND TABLE_NAME = 'OPR_CORRELATION_INBOX'"))
                    .isEqualTo(1);
            assertThat(count(
                            dataSource,
                            "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA <> 'INBOX'"
                                    + " AND TABLE_NAME = 'OPR_CORRELATION_INBOX'"))
                    .isZero();
            assertThat(uniqueIndexes(dataSource, "INBOX")).isEqualTo(1);
            assertThat(count(
                            dataSource,
                            "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_SCHEMA = 'INBOX'"
                                    + " AND TABLE_NAME = 'OPR_CORRELATION_INBOX' AND INDEX_NAME ="
                                    + " 'OPR_CORRELATION_INBOX_IDX_STATE'"))
                    .isEqualTo(1);

            CorrelationInbox inbox = new CorrelationInbox(engine);
            SubmitResult first =
                    inbox.submit(CorrelationRequest.message("m").messageId("x").build());
            assertThat(inbox.submit(CorrelationRequest.message("m")
                                    .messageId("x")
                                    .build())
                            .duplicate())
                    .isTrue();
            assertThat(first.duplicate()).isFalse();
            assertThat(inbox.count(InboxQuery.create())).isEqualTo(1);
        }
    }

    @Test
    void anExistingTableWithoutTheUniqueIndexGetsItWhenCreatingIsOn() throws SQLException {
        String url = url();
        ProcessEngineConfigurationImpl first = configuration(url, "true");
        first.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
        try (OpenEngine firstOpen = new OpenEngine(first.buildProcessEngine())) {
            DataSource dataSource = first.getDataSource();
            // a table left behind by an interrupted first start: created, but without the indexes
            execute(dataSource, "DROP INDEX " + UNIQUE_INDEX);
            assertThat(uniqueIndexes(dataSource, "PUBLIC")).isZero();

            ProcessEngineConfigurationImpl second = configuration(url, "true");
            second.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
            try (OpenEngine secondOpen = new OpenEngine(second.buildProcessEngine())) {
                assertThat(uniqueIndexes(dataSource, "PUBLIC")).isEqualTo(1);
                // and it is enforced: the same message id cannot be stored twice
                CorrelationInbox inbox = new CorrelationInbox(secondOpen.engine());
                inbox.submit(CorrelationRequest.message("m").messageId("once").build());
                assertThat(inbox.submit(CorrelationRequest.message("m")
                                        .messageId("once")
                                        .build())
                                .duplicate())
                        .isTrue();
                assertThatThrownBy(() -> execute(
                                dataSource,
                                "INSERT INTO " + InboxSettings.TABLE + " (" + InboxTable.COLUMNS + ") "
                                        + "SELECT 'other-id', REV_, MESSAGE_ID_, MESSAGE_NAME_, BUSINESS_KEY_, "
                                        + "TENANT_ID_, WITHOUT_TENANT_, PAYLOAD_, STATE_, DEAD_REASON_, ATTEMPTS_, "
                                        + "CREATED_AT_, TTL_MILLIS_, EXPIRES_AT_, NEXT_ATTEMPT_AT_, DELIVERED_AT_, "
                                        + "PROCESS_INSTANCE_ID_, JOB_ID_, LAST_ERROR_ FROM " + InboxSettings.TABLE))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining(UNIQUE_INDEX);
            }
        }
    }

    @Test
    void anExistingTableWithoutTheUniqueIndexIsRefusedWhenCreatingIsOff() throws SQLException {
        String url = url();
        ProcessEngineConfigurationImpl first = configuration(url, "true");
        first.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
        try (OpenEngine firstOpen = new OpenEngine(first.buildProcessEngine())) {
            DataSource dataSource = first.getDataSource();
            CorrelationInboxPlugin off = new CorrelationInboxPlugin();
            off.setCreateTable(false);
            ProcessEngineConfigurationImpl withIndex = configuration(url, "true");
            withIndex.getProcessEnginePlugins().add(off);
            // with the index in place, "create off" starts
            try (OpenEngine ok = new OpenEngine(withIndex.buildProcessEngine())) {
                assertThat(new CorrelationInbox(ok.engine()).count(InboxQuery.create()))
                        .isZero();
            }

            execute(dataSource, "DROP INDEX " + UNIQUE_INDEX);
            CorrelationInboxPlugin off2 = new CorrelationInboxPlugin();
            off2.setCreateTable(false);
            ProcessEngineConfigurationImpl without = configuration(url, "true");
            without.getProcessEnginePlugins().add(off2);

            assertThatThrownBy(without::buildProcessEngine)
                    .isInstanceOf(CorrelationInboxException.class)
                    .hasMessageContaining("no unique index on MESSAGE_ID_");
            assertThat(uniqueIndexes(dataSource, "PUBLIC")).isZero();
        }
    }

    @Test
    void aDatabaseErrorWhileCheckingTheTableIsNotReportedAsAMissingTable() throws SQLException {
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        try (OpenEngine engineOpen = new OpenEngine(configuration.buildProcessEngine())) {
            DataSource dataSource = configuration.getDataSource();

            // a schema that does not exist is not "table missing": the SQLException is the cause
            assertThatThrownBy(() -> InboxTable.ensure(dataSource, "NOSUCHSCHEMA." + InboxSettings.TABLE, true))
                    .isInstanceOf(CorrelationInboxException.class)
                    .hasMessageContaining("Cannot create or check the correlation inbox table")
                    .hasCauseInstanceOf(SQLException.class);
            assertThat(engineOpen.engine().getName()).isNotBlank();
        }
    }

    @Test
    void honoursTheEnginesTablePrefix() throws SQLException {
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        configuration.setDatabaseTablePrefix("");
        configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());

        try (OpenEngine engineOpen = new OpenEngine(configuration.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            CorrelationInbox inbox = new CorrelationInbox(engine);
            inbox.submit(CorrelationRequest.message("m").build());
            assertThat(inbox.count(InboxQuery.create())).isEqualTo(1);
        }
    }

    @Test
    void invalidMaxAttemptsRefusesToStart() {
        assertRefused(plugin -> plugin.setMaxAttempts(0), "maxAttempts must be at least 1");
    }

    @Test
    void invalidDelaysRefuseToStart() {
        assertRefused(plugin -> plugin.setInitialDelay(Duration.ZERO), "initialDelay must be a positive duration");
        assertRefused(plugin -> plugin.setMaxDelay(Duration.ofMillis(1)), "maxDelay PT0.001S must not be shorter");
        assertRefused(plugin -> plugin.setBackoffMultiplier(0.5), "backoffMultiplier must be at least 1");
        assertRefused(plugin -> plugin.setDefaultTtl(Duration.ofSeconds(-1)), "defaultTtl must be a positive duration");
        assertRefused(plugin -> plugin.setJobRetries(0), "jobRetries must be at least 1");
    }

    @Test
    void unboundedDurationsRefuseToStart() {
        assertRefused(
                plugin -> plugin.setMaxDelay(Duration.ofDays(36_501)), "maxDelay must not be longer than PT876000H");
        assertRefused(plugin -> plugin.setDefaultTtl(Duration.ofDays(36_501)), "defaultTtl must not be longer than");
        assertRefused(
                plugin -> {
                    plugin.setInitialDelay(Duration.ofDays(36_501));
                    plugin.setMaxDelay(Duration.ofDays(40_000));
                },
                "initialDelay must not be longer than");
    }

    private static void assertRefused(java.util.function.Consumer<CorrelationInboxPlugin> change, String message) {
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
        change.accept(plugin);
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        configuration.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    @Test
    void theDefaultTimeToLiveApplies() {
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
        plugin.setDefaultTtl(Duration.ofHours(2));
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        configuration.getProcessEnginePlugins().add(plugin);

        try (OpenEngine engineOpen = new OpenEngine(configuration.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            CorrelationInbox inbox = new CorrelationInbox(engine);
            InboxEntry defaulted =
                    inbox.submit(CorrelationRequest.message("m").build()).entry();
            InboxEntry own = inbox.submit(CorrelationRequest.message("m")
                            .ttl(Duration.ofMinutes(1))
                            .build())
                    .entry();

            assertThat(defaulted.ttl()).isEqualTo(Duration.ofHours(2));
            assertThat(defaulted.expiresAt()).isEqualTo(defaulted.createdAt().plus(Duration.ofHours(2)));
            assertThat(own.ttl()).isEqualTo(Duration.ofMinutes(1));
        }
    }

    @Test
    void theInboxNeedsThePlugin() {
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");

        try (OpenEngine engineOpen = new OpenEngine(configuration.buildProcessEngine())) {
            ProcessEngine engine = engineOpen.engine();
            assertThatThrownBy(() -> new CorrelationInbox(engine))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("has no CorrelationInboxPlugin");
        }
    }

    @Test
    void registeringThePluginTwiceIsRefused() {
        ProcessEngineConfigurationImpl configuration = configuration(url(), "true");
        configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
        configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("register the CorrelationInboxPlugin only once");
    }
}
