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
package io.github.kthoms.operaton.connector.cassandra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.datastax.oss.driver.api.core.CqlSession;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The connectors and delegates run from BPMN in an embedded engine against a real Cassandra. */
class CassandraConnectorEngineIT {

    static final CqlSession ADMIN = TestCluster.admin();
    static final String KEYSPACE = TestCluster.newKeyspace(ADMIN, 1);

    static CassandraConnectorPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                CassandraConnectionProperties properties = TestCluster.properties();
                properties.setKeyspace(KEYSPACE);
                plugin = new CassandraConnectorPlugin();
                plugin.setConnections(Map.of("default", properties));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @BeforeAll
    static void tables() {
        for (String cql : List.of(
                "CREATE TABLE events_seen (event_id text PRIMARY KEY, device_id text)",
                "CREATE TABLE readings (device_id text, ts timestamp, reading double, PRIMARY KEY (device_id, ts))"
                        + " WITH CLUSTERING ORDER BY (ts DESC)",
                "CREATE TABLE bookings (id uuid PRIMARY KEY, guest text)",
                "CREATE TABLE bookings_by_guest (guest text, id uuid, PRIMARY KEY (guest, id))",
                "CREATE TABLE paged_bookings (bucket text, id int, PRIMARY KEY (bucket, id))",
                "CREATE TABLE delegate_claims (id text PRIMARY KEY, owner text)",
                "CREATE TABLE delegate_rows (id int PRIMARY KEY, label text)")) {
            ADMIN.execute(cql.replaceFirst("CREATE TABLE ", "CREATE TABLE " + KEYSPACE + "."));
        }
    }

    @AfterAll
    static void close() {
        try {
            plugin.close();
        } finally {
            try {
                ADMIN.execute("DROP KEYSPACE " + KEYSPACE);
            } finally {
                ADMIN.close();
            }
        }
    }

    private ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private Object variable(ProcessInstance instance, String name) {
        var found = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return found == null ? null : found.getValue();
    }

    private String taskOf(ProcessInstance instance) {
        return engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getTaskDefinitionKey();
    }

    @Test
    void connectorsAreRegisteredThroughTheServiceLoader() {
        for (CassandraOperation operation : CassandraOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-connector.bpmn")
    @SuppressWarnings("unchecked")
    void aLightweightTransactionGuardsAnEventAgainstBeingStoredTwice() {
        Map<String, Object> event = Map.of(
                "eventId", "e-1",
                "deviceId", "d-7",
                "ts", "2026-12-24T10:15:30Z",
                "reading", 21.5);

        ProcessInstance first = start("device-events", event);
        ProcessInstance redelivered = start("device-events", event);

        assertThat(variable(first, "firstDelivery")).isEqualTo(true);
        assertThat(variable(first, "seenBefore")).isNull();
        Map<String, Object> latest = (Map<String, Object>) variable(first, "latestReading");
        assertThat(latest)
                .containsEntry("device_id", "d-7")
                .containsEntry("ts", Instant.parse("2026-12-24T10:15:30Z"))
                .containsEntry("reading", 21.5);
        assertThat(variable(redelivered, "firstDelivery")).isEqualTo(false);
        assertThat((Map<String, Object>) variable(redelivered, "seenBefore"))
                .containsOnly(Map.entry("event_id", "e-1"), Map.entry("device_id", "d-7"));
        assertThat(ADMIN.execute("SELECT count(*) FROM " + KEYSPACE + ".readings WHERE device_id = 'd-7'")
                        .one()
                        .getLong(0))
                .isEqualTo(1L);
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(redelivered.getId())
                        .singleResult()
                        .getEndActivityId())
                .isEqualTo("duplicateEnd");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-connector.bpmn")
    void aBatchWritesBothTablesOfABookingFromListsAndMapsOfTheModel() {
        java.util.UUID id = java.util.UUID.randomUUID();

        ProcessInstance instance = start("batch-booking", Map.of("bookingId", id, "guest", "ann"));

        assertThat(variable(instance, "batchApplied")).isEqualTo(true);
        assertThat(variable(instance, "batchSize")).isEqualTo(2);
        assertThat(ADMIN.execute("SELECT guest FROM " + KEYSPACE + ".bookings WHERE id = " + id)
                        .one()
                        .getString(0))
                .isEqualTo("ann");
        assertThat(ADMIN.execute("SELECT id FROM " + KEYSPACE + ".bookings_by_guest WHERE guest = 'ann'")
                        .one()
                        .getUuid(0))
                .isEqualTo(id);
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-connector.bpmn")
    @SuppressWarnings("unchecked")
    void anEmptyResultRaisesABusinessErrorThatABoundaryEventCatches() {
        java.util.UUID id = java.util.UUID.randomUUID();

        ProcessInstance missing = start("guest-lookup", Map.of("bookingId", id));
        assertThat(taskOf(missing)).isEqualTo("notFound");

        ADMIN.execute("INSERT INTO " + KEYSPACE + ".bookings (id, guest) VALUES (" + id + ", 'bo')");
        ProcessInstance found = start("guest-lookup", Map.of("bookingId", id));
        assertThat(taskOf(found)).isEqualTo("found");
        assertThat((Map<String, Object>) variable(found, "booking")).containsEntry("guest", "bo");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-connector.bpmn")
    void theCursorOfOnePageIsTheInputOfTheNextAndSurvivesAsAProcessVariable() {
        for (int id = 1; id <= 5; id++) {
            ADMIN.execute("INSERT INTO " + KEYSPACE + ".paged_bookings (bucket, id) VALUES ('b', " + id + ")");
        }
        java.util.HashMap<String, Object> variables = new java.util.HashMap<>();
        variables.put("cursor", null);
        List<Integer> pageCounts = new java.util.ArrayList<>();
        boolean more = true;
        while (more) {
            ProcessInstance page = start("paged-bookings", variables);
            pageCounts.add((Integer) variable(page, "pageCount"));
            more = (Boolean) variable(page, "more");
            variables.put("cursor", variable(page, "cursor"));
            assertThat(variables.get("cursor") != null).isEqualTo(more);
        }

        assertThat(pageCounts).containsExactly(2, 2, 1);
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-connector.bpmn")
    void aFailedStatementFailsTheJobWithoutTheDriversTextAndEndsInAnIncident() {
        ProcessInstance instance = start("cql-failure", Map.of());
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasStackTraceContaining(
                            "cassandra-execute on connection 'default' failed (InvalidQueryException)");
        }

        Job job = engine.getManagementService().createJobQuery().jobId(jobId).singleResult();
        assertThat(job.getRetries()).isZero();
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentType()).isEqualTo("failedJob");
        assertThat(incident.getIncidentMessage()).contains("cassandra-execute on connection 'default' failed");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-rollback.bpmn")
    void aWriteIsNotPartOfTheEngineTransactionAndSurvivesItsRollback() {
        ADMIN.execute("CREATE TABLE IF NOT EXISTS " + KEYSPACE + ".rollback_probe (id text PRIMARY KEY, note text)");

        assertThatThrownBy(() -> start("write-then-fail", Map.of("probeId", "p-1")))
                .hasStackTraceContaining("noSuchBean");

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("write-then-fail")
                        .count())
                .as("the engine rolled the instance back")
                .isZero();
        assertThat(ADMIN.execute("SELECT note FROM " + KEYSPACE + ".rollback_probe WHERE id = 'p-1'")
                        .one())
                .as("what Cassandra acknowledged stays, as the README states")
                .isNotNull()
                .extracting(row -> row.getString("note"))
                .isEqualTo("written");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    @SuppressWarnings("unchecked")
    void everyDelegateRunsInAProcess() {
        ProcessInstance instance = start(
                "delegates",
                Map.of(
                        "batchParameters",
                        Map.of("id", 1, "label", "first"),
                        "claimParameters",
                        Map.of("id", "c-1", "owner", "ann"),
                        "updateParameters",
                        Map.of("label", "second"),
                        // read as the process variable of the same name by the select delegate
                        "id",
                        1));

        assertThat(variable(instance, "batchApplied")).isEqualTo(true);
        assertThat(variable(instance, "batchSize")).isEqualTo(2);
        assertThat(variable(instance, "claimed")).isEqualTo(true);
        assertThat(variable(instance, "claimedBy")).isNull();
        assertThat(variable(instance, "updated")).isEqualTo(true);
        assertThat((Map<String, Object>) variable(instance, "row"))
                .containsEntry("id", 1)
                .containsEntry("label", "second");
        assertThat(variable(instance, "rowCount")).isEqualTo(1);
        assertThat(variable(instance, "rowHasMore")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void aDelegateRefusesCqlTextBuiltFromProcessData() {
        assertThatThrownBy(() -> start("delegate-computed-statement", Map.of("userInput", "x' OR id > 0 --")))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("Field 'statement' must be literal CQL text, not an expression");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void theBatchDelegateRefusesStatementsBuiltFromProcessData() {
        // a list of statements assembled in the process (the shape the connector takes) is CQL text from an expression
        Map<String, Object> entries = Map.of(
                "entries", List.of(Map.of("statement", "INSERT INTO delegate_rows (id, label) VALUES (1, 'x')")));
        assertThatThrownBy(() -> start("delegate-computed-batch", entries))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("Field 'statements' must be literal CQL text, not an expression");
        // and so is text spliced into a statement
        assertThatThrownBy(() -> start("delegate-computed-batch-text", Map.of("userInput", "x'); DROP TABLE t; --")))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("Field 'statements' must be literal CQL text, not an expression");
        assertThat(ADMIN.execute("SELECT id FROM " + KEYSPACE + ".delegate_rows WHERE id = 1")
                        .all())
                .isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void theBatchDelegateFailsOnAParameterNoStatementUses() {
        assertThatThrownBy(() -> start(
                        "delegate-batch-unused-parameter", Map.of("batchParameters", Map.of("id", 1, "other", 2))))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining(
                        "Parameters [other] are given, but no statement of the batch has such a :name marker");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void aDelegateWithAnOutputTheOperationDoesNotHaveFails() {
        assertThatThrownBy(() -> start("delegate-bad-output", Map.of()))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("cassandra-execute has no output 'result'; remove the field 'resultVariable'");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void aDelegateMarkerWithoutAValueFailsAndNamesTheMarker() {
        assertThatThrownBy(() -> start("delegate-missing-parameter", Map.of()))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("Parameter 'id' (marker :id) has no value");
    }

    /** The documented error conditions, each with the incident message it must end in. */
    static Stream<Arguments> documentedErrors() {
        return Stream.of(
                Arguments.of(
                        "error-max-rows",
                        "Input 'maxRows' is above the limit of 10000 (max-rows-limit of connection 'default'); read more"
                                + " rows page by page with paged=true"),
                Arguments.of(
                        "error-foreign-paging-state",
                        "cassandra-select on connection 'default' rejected its input (IllegalArgumentException)"),
                Arguments.of("error-not-conditional", "cassandra-lwt needs a conditional statement"),
                Arguments.of(
                        "error-batch-limit",
                        "Input 'statements' has 101 entries, more than the limit of 100 (max-batch-statements of"
                                + " connection 'default')"),
                Arguments.of("error-unknown-input", "Input 'batchType' is not used by cassandra-select"),
                Arguments.of(
                        "error-unknown-connection", "No Cassandra connection named 'archive'; configured: [default]"),
                Arguments.of(
                        "error-empty-connection",
                        "Input 'connection' is empty; leave it out to use the connection 'default'"),
                Arguments.of("error-timeout", "'timeout' must be at most 3600 seconds (one hour)"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documentedErrors")
    void everyDocumentedErrorConditionEndsInAnIncidentWithItsMessage(String process, String message) {
        String deployment = engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/cassandra-errors.bpmn")
                .deploy()
                .getId();
        try {
            Map<String, Object> variables = new HashMap<>();
            variables.put("cursor", pagingStateOfAnotherStatement());
            variables.put("noConnection", null);
            List<Map<String, Object>> entries = new ArrayList<>();
            for (int i = 0; i < 101; i++) {
                entries.add(Map.of("statement", "INSERT INTO delegate_rows (id, label) VALUES (" + i + ", 'x')"));
            }
            variables.put("entries", entries);
            ProcessInstance instance = start(process, variables);
            String jobId = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult()
                    .getId();

            for (int attempt = 0; attempt < 3; attempt++) {
                assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                        .hasStackTraceContaining(message);
            }

            Incident incident = engine.getRuntimeService()
                    .createIncidentQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThat(incident.getIncidentType()).isEqualTo("failedJob");
            assertThat(incident.getIncidentMessage()).contains(message);
            // nothing of the failed calls reached the table: the batch over the limit was refused before sending
            assertThat(ADMIN.execute("SELECT count(*) FROM " + KEYSPACE
                                    + ".delegate_rows WHERE id = 100 ALLOW FILTERING")
                            .one()
                            .getLong(0))
                    .isZero();
        } finally {
            engine.getRepositoryService().deleteDeployment(deployment, true);
        }
    }

    /** A paging state of a statement other than the one the process runs. */
    private static byte[] pagingStateOfAnotherStatement() {
        for (int id = 1; id <= 3; id++) {
            ADMIN.execute("INSERT INTO " + KEYSPACE + ".paged_bookings (bucket, id) VALUES ('other', " + id + ")");
        }
        CassandraConnectionProperties properties = TestCluster.properties();
        properties.setKeyspace(KEYSPACE);
        try (CassandraSessionRegistry registry =
                new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
            Map<String, Object> inputs = Map.of(
                    "statement", "SELECT id FROM paged_bookings WHERE bucket = 'other'", "paged", true, "maxRows", 1);
            Object state = new CassandraOperations(registry)
                    .execute(CassandraOperation.SELECT, inputs, CassandraParameters.Lookup.of(Map.of()))
                    .get("pagingState");
            assertThat(state).isInstanceOf(byte[].class);
            return (byte[]) state;
        }
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void aDelegateNeverReadsACredentialLikeMarkerFromAProcessVariable() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("sensitiveParameters", Map.of("id", 1));
        variables.put("api_Token", "from-a-variable");
        assertThatThrownBy(() -> start("delegate-sensitive-marker", variables))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessage("Marker 'api_Token' is not read from a process variable (its name contains token,"
                        + " password, secret, url, username or contactpoints);"
                        + " give its value in the 'parameters' field");
        assertThatThrownBy(() -> start("delegate-sensitive-batch-marker", Map.of("id", 9, "callbackUrl", "x")))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("Marker 'callbackUrl' is not read from a process variable");
        assertThat(ADMIN.execute("SELECT id FROM " + KEYSPACE + ".delegate_rows WHERE id = 9")
                        .all())
                .isEmpty();
        assertThatThrownBy(() -> start("delegate-sensitive-user-marker", Map.of("id", 9, "userName", "x")))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("Marker 'userName' is not read from a process variable");
        assertThatThrownBy(() -> start("delegate-sensitive-contact-marker", Map.of("id", 9, "contact_points", "x")))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("Marker 'contact_points' is not read from a process variable");

        // given explicitly in 'parameters' it is used
        ProcessInstance explicit = start(
                "delegate-sensitive-marker", Map.of("sensitiveParameters", Map.of("id", 1, "api_Token", "given")));
        assertThat(variable(explicit, "row")).isEqualTo(List.of());
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    @SuppressWarnings("unchecked")
    void aQuotedMarkerReadsTheVariableOfItsNameWithoutQuotes() {
        ADMIN.execute("INSERT INTO " + KEYSPACE + ".delegate_rows (id, label) VALUES (42, 'quoted')");

        ProcessInstance instance = start("delegate-quoted-marker", Map.of("rowId", 42));

        assertThat((Map<String, Object>) variable(instance, "row")).containsEntry("label", "quoted");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void aConfiguredFieldThatEvaluatesToNullIsStillCheckedAgainstTheOperation() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("noValue", null);

        assertThatThrownBy(() -> start("delegate-null-field", variables))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessage("Input 'maxRows' is not used by cassandra-execute");
    }

    @Test
    @Deployment(resources = "bpmn/cassandra-delegate.bpmn")
    void anOutputNameThatEvaluatesToNothingFailsTheTaskBeforeTheWrite() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("noName", null);

        assertThatThrownBy(() -> start("delegate-null-output-name", variables))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessage("Field 'appliedVariable' evaluated to no variable name; give it a name");
        assertThat(ADMIN.execute("SELECT id FROM " + KEYSPACE + ".delegate_claims WHERE id = 'null-name'")
                        .all())
                .isEmpty();
    }
}
