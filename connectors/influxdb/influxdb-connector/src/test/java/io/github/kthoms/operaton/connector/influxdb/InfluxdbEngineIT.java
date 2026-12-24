/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/** The connectors and the delegates run from BPMN in an embedded engine against a real InfluxDB 2.7. */
class InfluxdbEngineIT {

    private static final StubServer BROKEN_CONFIRMATION = new StubServer(exchange -> {
        exchange.getResponseHeaders().add("X-Influxdb-Version", "v2.7.0");
        exchange.sendResponseHeaders(200, 500);
        exchange.getResponseBody().write("part".getBytes());
        exchange.getResponseBody().flush();
        exchange.getResponseBody().close();
        exchange.close();
    });

    static InfluxdbPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                InfluxdbInstance wrongToken = InfluxdbSupport.instance();
                wrongToken.setToken("a-wrong-throwaway-token-0000");
                InfluxdbInstance stub = new InfluxdbInstance();
                stub.setUrl(BROKEN_CONFIRMATION.url());
                stub.setToken("stub-throwaway-token-0123456789");
                stub.setOrg("plant");
                stub.setBucket("sensors");
                stub.setRequestTimeout(Duration.ofSeconds(10));
                plugin = new InfluxdbPlugin();
                plugin.setConnections(
                        Map.of("default", InfluxdbSupport.instance(), "unauthorized", wrongToken, "stub", stub));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @AfterAll
    static void close() {
        plugin.close();
        BROKEN_CONFIRMATION.close();
    }

    private static Map<String, Object> variables(String measurement) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("measurement", measurement);
        variables.put("host", "h 1,x");
        variables.put("rangeStart", "2004-03-04T00:00:00Z");
        variables.put("rangeStop", "2004-03-05T00:00:00Z");
        variables.put(
                "points",
                List.of(InfluxdbSupport.point(
                        measurement, in("host", "h 1,x"), in("v", 42L, "text", "t"), "2004-03-04T10:00:00Z")));
        return variables;
    }

    private static Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static Object historic(ProcessInstance instance, String name) {
        var found = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return found == null ? null : found.getValue();
    }

    @Test
    void connectorsAreRegisteredThroughTheServiceLoader() {
        for (InfluxdbOperation operation : InfluxdbOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-connector.bpmn")
    @SuppressWarnings("unchecked")
    void writeQueryAndDeleteConnectorsRunInAProcess() {
        String measurement = InfluxdbSupport.uniqueMeasurement();

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("roundtrip", variables(measurement));

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "written")).isEqualTo(1);
        assertThat(historic(instance, "writeServerVersion")).isInstanceOf(String.class);
        assertThat(historic(instance, "rowCount")).isEqualTo(2);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) historic(instance, "rows");
        assertThat(rows).extracting(row -> row.get("_field")).containsExactlyInAnyOrder("v", "text");
        assertThat(rows).extracting(row -> row.get("host")).containsOnly("h 1,x");
        assertThat(InfluxdbSupport.rows(InfluxdbSupport.registry(), measurement))
                .isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-delegate.bpmn")
    void theDelegatesRunInAProcessAndWriteTheResultsAsVariables() {
        String measurement = InfluxdbSupport.uniqueMeasurement();

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("delegate-roundtrip", variables(measurement));

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "influxdbPointCount")).isEqualTo(1);
        assertThat(historic(instance, "influxdbRowCount")).isEqualTo(2);
        assertThat(historic(instance, "influxdbTruncated")).isEqualTo(false);
        assertThat((String) historic(instance, "influxdbRowsJson"))
                .startsWith("[{")
                .contains("\"_value\":42", "\"host\":\"h 1,x\"", "\"_time\":\"2004-03-04T10:00:00Z\"");
        assertThat(historic(instance, "deletedServerVersion")).isInstanceOf(String.class);
        assertThat(InfluxdbSupport.rows(InfluxdbSupport.registry(), measurement))
                .isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-delegate.bpmn")
    void aRowsTextLongerThanTheStringVariableLimitIsStoredAsAJsonValueThatReadsBackAsTheSameText() {
        String measurement = InfluxdbSupport.uniqueMeasurement();
        String longText = "x".repeat(3000);
        Map<String, Object> variables = variables(measurement);
        variables.put(
                "points",
                List.of(InfluxdbSupport.point(
                        measurement, in("host", "h"), in("text", longText), "2004-03-04T10:00:00Z")));
        variables.put("rangeStart", "2004-03-04T00:00:00Z");
        variables.put("rangeStop", "2004-03-05T00:00:00Z");

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("delegate-roundtrip", variables);

        assertThat(instance.isEnded()).isTrue();
        assertThat((String) historic(instance, "influxdbRowsJson"))
                .hasSizeGreaterThan(3000)
                .contains(longText);
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-write-to.bpmn")
    void aConfirmedWriteWhoseAnswerBreaksCompletesTheStepAndLeavesTheServerVersionNull() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("write-to", Map.of("connection", "stub"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        engine.getManagementService().executeJob(job.getId());

        assertThat(historic(instance, "written")).isEqualTo(1);
        assertThat(historic(instance, "writeServerVersion")).isNull();
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-write-to.bpmn")
    void aFailedCallFailsTheJobWithTheStatusAndNoBodyAndDecrementsTheRetries() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("write-to", Map.of("connection", "unauthorized"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .isInstanceOf(InfluxdbApiException.class)
                .hasMessageContaining("401")
                .hasMessageContaining("unauthorized")
                .hasMessageNotContaining("a-wrong-throwaway");

        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isEqualTo(job.getRetries() - 1);
        assertThat(failed.getExceptionMessage()).contains("401");
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-write-to.bpmn")
    void anUnknownConnectionFailsTheJob() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("write-to", Map.of("connection", "nope"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("unknown connection")
                .hasMessageContaining("default");
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-delegate-local.bpmn")
    void aDelegateRefusesALocalVariableNamedLikeACredentialWithoutItsValue() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("delegate-local", Map.of("connection", "default")))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("parameter 'token' is not accepted")
                .hasMessageNotContaining("leaked-value-123");
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-delegate-flat.bpmn")
    void aProcessVariableNamedLikeACredentialDoesNotBreakTheDelegate() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("url", "a business value");
        variables.put("org", "a business value");
        variables.put("Token", "a business value");
        // not declared as an input parameter: never read, so the write goes to the default bucket
        variables.put("bucket", "no-such-bucket");
        variables.put("connection", "default");
        variables.put("points", "[{\"measurement\":\"m\",\"fields\":{\"v\":1}}]");
        variables.put("resultPrefix", "flat");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("delegate-flat", variables);

        assertThat(instance.isEnded()).isTrue();
        assertThat(historic(instance, "flatPointCount")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/influxdb-delegate-flat.bpmn")
    void aBlankResultPrefixFailsTheDelegateNamingTheParameterBeforeAnyWrite() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("connection", "default");
        variables.put("points", "[{\"measurement\":\"m\",\"fields\":{\"v\":1}}]");
        variables.put("resultPrefix", "  ");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("delegate-flat", variables))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("parameter 'resultPrefix' must not be blank");
    }
}
