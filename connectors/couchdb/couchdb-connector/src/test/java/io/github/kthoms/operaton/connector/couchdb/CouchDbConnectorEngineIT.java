/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** The connectors run from BPMN in an embedded engine against a real CouchDB. */
class CouchDbConnectorEngineIT {

    static final int LIMIT = 200;
    static final String NO_INDEX_WARNING = "No matching index found, create an index to optimize query time.";

    static CouchDbConnectorPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                plugin = new CouchDbConnectorPlugin();
                CouchDbConnectionProperties dead = new CouchDbConnectionProperties();
                dead.setUrl("http://127.0.0.1:1");
                CouchDbConnectionProperties limit200 = CouchDbSupport.properties();
                limit200.setStringVariableLimit(LIMIT);
                CouchDbConnectionProperties limit20 = CouchDbSupport.properties();
                limit20.setStringVariableLimit(20);
                plugin.setConnections(Map.of(
                        "default", CouchDbSupport.properties(),
                        "dead", dead,
                        "limit200", limit200,
                        "limit20", limit20));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @AfterAll
    static void close() {
        plugin.close();
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-connector.bpmn")
    @SuppressWarnings("unchecked")
    void everyConnectorRunsInAProcess() {
        String db = CouchDbSupport.newDatabase();
        CouchDbSupport.store(
                db,
                "_design/inspections",
                "{\"views\": {\"by-status\": {\"map\": \"function (doc) { emit(doc.status, 1); }\","
                        + " \"reduce\": \"_count\"}}}");
        Map<String, Object> variables = new HashMap<>();
        variables.put("database", db);
        variables.put("inspectionId", "insp-1");
        variables.put("site", "S-7");
        variables.put("checklist", List.of("fire exits", "extinguishers"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("inspections-crud", variables);

        String storedRev = (String) variable(instance, "inspectionRev");
        assertThat(storedRev).startsWith("1-");
        Map<String, Object> inspection = (Map<String, Object>) variable(instance, "inspection");
        assertThat(inspection)
                .containsEntry("_id", "insp-1")
                .containsEntry("_rev", storedRev)
                .containsEntry("site", "S-7")
                .containsEntry("status", "OPEN")
                .containsEntry("checklist", List.of("fire exits", "extinguishers"));
        assertThat((String) variable(instance, "closedRev")).startsWith("2-");
        assertThat(variable(instance, "planned")).isEqualTo(3L);
        assertThat((List<Map<String, Object>>) variable(instance, "openInspections"))
                .containsExactly(Map.of("_id", "f-1"), Map.of("_id", "f-2"));
        assertThat(variable(instance, "openCount")).isEqualTo(2L);
        assertThat(variable(instance, "statusCounts"))
                .isEqualTo(List.of(Map.of("key", "CLOSED", "value", 1), Map.of("key", "OPEN", "value", 3)));
        assertThat(variable(instance, "removed")).isEqualTo(true);

        assertThat(CouchDbSupport.document(db, "insp-1")).isNull();
        assertThat(CouchDbSupport.document(db, "f-3").path("site").asText()).isEqualTo("other");
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-conflict.bpmn")
    void aConflictWithConflictErrorCodeIsCaughtByTheErrorBoundaryEvent() {
        String db = CouchDbSupport.newDatabase();
        String readRev = CouchDbSupport.store(db, "insp-1", "{\"status\": \"OPEN\"}");
        // someone else changes the inspection after the process read it
        String newerRev = CouchDbSupport.store(
                db, "insp-1", "{\"_rev\": \"" + readRev + "\", \"status\": \"OPEN\", \"note\": \"x\"}");
        Map<String, Object> variables = new HashMap<>();
        variables.put("database", db);
        variables.put("inspectionId", "insp-1");
        variables.put("readRev", readRev);
        variables.put("conflictErrorCode", "INSPECTION_CHANGED");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("close-inspection", variables);

        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("reviewChange");
        assertThat((String) variable(instance, "conflictMessage"))
                .isEqualTo("Revision conflict: document 'insp-1' in database '" + db + "' has changed since revision "
                        + readRev + " was read");
        assertThat(CouchDbSupport.document(db, "insp-1").path("_rev").asText()).isEqualTo(newerRev);
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-conflict.bpmn")
    void theCurrentRevisionClosesTheInspection() {
        String db = CouchDbSupport.newDatabase();
        String readRev = CouchDbSupport.store(db, "insp-1", "{\"status\": \"OPEN\"}");
        Map<String, Object> variables = new HashMap<>();
        variables.put("database", db);
        variables.put("inspectionId", "insp-1");
        variables.put("readRev", readRev);
        variables.put("conflictErrorCode", "INSPECTION_CHANGED");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("close-inspection", variables);

        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("closed");
        assertThat(CouchDbSupport.document(db, "insp-1").path("status").asText())
                .isEqualTo("CLOSED");
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-conflict.bpmn")
    void aConflictWithoutConflictErrorCodeFailsTheTaskAndRollsBackTheInstance() {
        String db = CouchDbSupport.newDatabase();
        String readRev = CouchDbSupport.store(db, "insp-1", "{\"status\": \"OPEN\"}");
        CouchDbSupport.store(db, "insp-1", "{\"_rev\": \"" + readRev + "\", \"status\": \"OPEN\"}");
        Map<String, Object> variables = new HashMap<>();
        variables.put("database", db);
        variables.put("inspectionId", "insp-1");
        variables.put("readRev", readRev);
        variables.put("conflictErrorCode", null);

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("close-inspection", variables))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("couchdb-put on connection 'default'")
                .hasMessageContaining("Revision conflict");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    private ProcessInstance longText(String connection, String findConnection, String database, String docId) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("connection", connection);
        variables.put("findConnection", findConnection);
        variables.put("database", database);
        variables.put("docId", docId);
        return engine.getRuntimeService().startProcessInstanceByKey("long-text", variables);
    }

    private TypedValue typed(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariableTyped(instance.getId(), name, true);
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-long-text.bpmn")
    void anIdAtTheStringVariableLimitIsStoredAsAStringVariable() {
        String docId = "d".repeat(LIMIT);

        ProcessInstance instance = longText("limit200", "limit200", CouchDbSupport.newDatabase(), docId);

        TypedValue savedId = typed(instance, "savedId");
        assertThat(savedId.getType()).isEqualTo(ValueType.STRING);
        assertThat(savedId.getValue()).isEqualTo(docId);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "findWarning"))
                .isEqualTo(NO_INDEX_WARNING);
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-long-text.bpmn")
    void anIdOneOverTheLimitIsRefusedBeforeAnythingIsWritten() {
        String db = CouchDbSupport.newDatabase();
        String docId = "d".repeat(LIMIT + 1);

        assertThatThrownBy(() -> longText("limit200", "limit200", db, docId))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("The document id has 201 characters, more than the string-variable-limit (200)"
                        + " of connection 'limit200'");
        assertThat(CouchDbSupport.document(db, docId)).isNull();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-long-text.bpmn")
    void anIdInsideTheDocumentIsCheckedAgainstTheLimitAsWell() {
        String db = CouchDbSupport.newDatabase();
        Map<String, Object> variables = new HashMap<>();
        variables.put("connection", "limit200");
        variables.put("database", db);
        variables.put("docId", "d".repeat(LIMIT + 1));

        assertThatThrownBy(
                        () -> engine.getRuntimeService().startProcessInstanceByKey("long-text-in-document", variables))
                .hasMessageContaining("The document id has 201 characters");
        assertThat(CouchDbSupport.document(db, "d".repeat(LIMIT + 1))).isNull();

        variables.put("docId", "d".repeat(LIMIT));
        engine.getRuntimeService().startProcessInstanceByKey("long-text-in-document", variables);
        assertThat(CouchDbSupport.document(db, "d".repeat(LIMIT))).isNotNull();
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-long-text.bpmn")
    void aLimitBelowTheLongestRevisionRefusesWritesBeforeTheCall() {
        String db = CouchDbSupport.newDatabase();

        assertThatThrownBy(() -> longText("limit20", "limit20", db, "short"))
                .hasMessageContaining("string-variable-limit 20 of connection 'limit20' is too small for the output"
                        + " 'rev' (a CouchDB revision has up to 139 characters)");
        assertThat(CouchDbSupport.document(db, "short")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-long-text.bpmn")
    void couchDbsWarningIsShortenedToTheStringVariableLimit() {
        ProcessInstance instance = longText("limit200", "limit20", CouchDbSupport.newDatabase(), "w-1");

        TypedValue warning = typed(instance, "findWarning");
        assertThat(warning.getType()).isEqualTo(ValueType.STRING);
        assertThat(warning.getValue()).isEqualTo(NO_INDEX_WARNING.substring(0, 19) + "\u2026");
    }

    @Test
    @Deployment(resources = "bpmn/couchdb-unreachable.bpmn")
    void anUnreachableCouchDbFailsTheTaskAndRollsBackTheInstance() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("unreachable"))
                .hasStackTraceContaining("couchdb-get on connection 'dead'")
                .hasStackTraceContaining("cannot connect");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }
}
