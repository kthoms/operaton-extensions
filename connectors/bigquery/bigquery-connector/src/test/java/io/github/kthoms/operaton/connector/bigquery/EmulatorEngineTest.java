/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connectors and delegates run from BPMN in an embedded engine against the BigQuery emulator. */
class EmulatorEngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy(
                "bigquery-query",
                "bigquery-query-limited",
                "bigquery-query-delegate",
                "bigquery-query-delegate-bare",
                "bigquery-inline",
                "bigquery-unknown-parameter",
                "bigquery-insert",
                "bigquery-insert-without-job",
                "bigquery-insert-delegate");
    }

    private static List<List<String>> auditRows(String month) {
        return EmulatorSupport.select(
                "SELECT month, CAST(total AS STRING), orders FROM " + DATASET + ".audit WHERE month = '" + month + "'");
    }

    // ------------------------------------------------------------------------------------ round 1: happy paths

    @Test
    void theQueryConnectorStoresTheRowsAsJson() {
        ProcessInstance instance = start("bigquery-query", Map.of("customer", "acme"));

        String json = (String) historic(instance, "rowsJson");
        assertThat(json).startsWith("[{\"id\":1,\"customer\":\"acme\",\"amount\":\"10.5");
        assertThat(json).contains("\"id\":2").contains("\"created\":\"2026-01-06T11:30:00Z\"");
        assertThat(historic(instance, "rowCount")).isEqualTo(2);
        assertThat(historic(instance, "truncated")).isEqualTo(false);
        assertThat((String) historic(instance, "jobId")).startsWith("operaton-q-");
    }

    @Test
    void theQueryDelegateWritesPrefixedVariables() {
        ProcessInstance instance = start("bigquery-query-delegate", Map.of("customer", "globex"));

        assertThat((String) historic(instance, "reportRowsJson")).startsWith("[{\"id\":3,\"customer\":\"globex\"");
        assertThat(historic(instance, "reportRowCount")).isEqualTo(1);
        assertThat(historic(instance, "reportTruncated")).isEqualTo(false);
    }

    /** The names a delegate refuses as call input (CFG-12): the class table, one process per name, in any case. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "Token",
                "accessToken",
                "access_token",
                "apiKey",
                "api_key",
                "secret",
                "PASSWORD",
                "url",
                "baseUrl",
                "base_url",
                "endpoint",
                "host",
                "authorization",
                "headers",
                "credentials",
                "credentialsFile",
                "credentials_file",
                "credentialsJson",
                "credentials_json",
                "projectId",
                "project_id",
                "anonymous"
            })
    void aDelegateRefusesACredentialOrEndpointNameNamingTheVariableNeverTheValue(String name) {
        assertThatThrownBy(() -> start("bigquery-query-delegate-bare", Map.of(name, "THE-SECRET-VALUE")))
                .hasMessageContaining("bigquery-query: local variable '" + name + "' is not accepted")
                .hasMessageContaining("configuration")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("THE-SECRET-VALUE"));
    }

    @Test
    void aDelegateLeavesOtherLocalVariablesAlone() {
        // not refused: the call then fails for the missing query, not for the variable
        assertThatThrownBy(() -> start("bigquery-query-delegate-bare", Map.of("customer", "acme")))
                .hasMessageContaining("give exactly one of 'queryName'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("not accepted"));
    }

    @Test
    void theInsertConnectorInAJobWritesTheRowWithDerivedInsertIds() {
        ProcessInstance instance = start(
                "bigquery-insert",
                Map.of(
                        "dataset",
                        DATASET,
                        "rows",
                        List.of(Map.of("month", "2026-01", "total", "116.49", "orders", 3))));
        assertThat(auditRows("2026-01")).isEmpty();

        executeJob(instance);

        assertThat(historic(instance, "insertedRows")).isEqualTo(1);
        assertThat((String) historic(instance, "insertIdPrefix")).hasSize(32);
        assertThat(auditRows("2026-01")).hasSize(1).allSatisfy(r -> {
            assertThat(r.get(0)).isEqualTo("2026-01");
            assertThat(r.get(2)).isEqualTo("3");
        });
    }

    @Test
    void theInsertDelegateWritesThePrefixedVariables() {
        ProcessInstance instance = start(
                "bigquery-insert-delegate",
                Map.of("dataset", DATASET, "rows", List.of(Map.of("month", "2026-02", "total", "1.00", "orders", 1))));

        executeJob(instance);

        assertThat(historic(instance, "auditInsertedRows")).isEqualTo(1);
        assertThat(auditRows("2026-02")).hasSize(1);
    }

    // ------------------------------------------------------------------------------ round 2: bad input

    @Test
    void hostileProcessVariablesAreBoundAsParameters() {
        ProcessInstance instance = start("bigquery-query", Map.of("customer", "acme' OR '1'='1"));

        assertThat(historic(instance, "rowCount")).isEqualTo(0);
        assertThat(historic(instance, "rowsJson")).isEqualTo("[]");
    }

    @Test
    void moreRowsThanTheLimitFailTheTaskWithTheContext() {
        assertThatThrownBy(() ->
                        start("bigquery-query-limited", Map.of("customer", "acme", "maxRows", 1, "truncate", false)))
                .hasMessageContaining("returned more than 1 rows")
                .hasMessageContaining("truncate=true");
    }

    @Test
    void truncateAcceptsTheFirstRows() {
        ProcessInstance instance =
                start("bigquery-query-limited", Map.of("customer", "acme", "maxRows", 1, "truncate", true));

        assertThat(historic(instance, "rowCount")).isEqualTo(1);
        assertThat(historic(instance, "truncated")).isEqualTo(true);
    }

    @Test
    void aMaxRowsOverTheConnectionsCeilingFailsTheTask() {
        assertThatThrownBy(() ->
                        start("bigquery-query-limited", Map.of("customer", "acme", "maxRows", 51, "truncate", true)))
                .hasMessageContaining("maxRows must be between 1 and 50");
    }

    @Test
    void anUnknownParameterIsRejectedNotIgnored() {
        assertThatThrownBy(() -> start("bigquery-unknown-parameter", Map.of()))
                .hasMessageContaining("unknown parameter(s) [bogus]");
    }

    @Test
    void anInlineQueryNeedsAConnectionThatAllowsIt() {
        assertThatThrownBy(() -> start("bigquery-inline", Map.of("connection", "reporting", "sql", "SELECT 1")))
                .hasMessageContaining("connection 'reporting' does not allow inline queries");

        ProcessInstance instance = start("bigquery-inline", Map.of("connection", "adhoc", "sql", "SELECT 1 AS one"));

        assertThat(historic(instance, "rowsJson")).isEqualTo("[{\"one\":1}]");
    }

    @Test
    void anUnknownConnectionFailsWithTheConfiguredNames() {
        assertThatThrownBy(() -> start("bigquery-inline", Map.of("connection", "nope", "sql", "SELECT 1")))
                .hasMessageContaining("Unknown BigQuery connection 'nope'")
                .hasMessageContaining("reporting")
                .hasMessageContaining("adhoc");
    }

    @Test
    void aSqlErrorFailsTheTaskWithJobIdAndMessage() {
        assertThatThrownBy(() -> start("bigquery-inline", Map.of("connection", "adhoc", "sql", "SELECT 1 +")))
                .hasMessageContaining("query failed: job operaton-q-");
    }

    // ------------------------------------------------------------------------------ round 3: failure

    @Test
    void anInsertOutsideAJobFailsBeforeAnythingIsSent() {
        assertThatThrownBy(() -> start(
                        "bigquery-insert-without-job",
                        Map.of(
                                "dataset",
                                DATASET,
                                "rows",
                                List.of(Map.of("month", "2026-03", "total", "1", "orders", 1)))))
                .hasMessageContaining("needs an idempotency key")
                .hasMessageContaining("asyncBefore");

        assertThat(auditRows("2026-03")).isEmpty();
    }
}
