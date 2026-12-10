/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.INCIDENT;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.TABLE;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.incident;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": {@code create} and
 * {@code update} return the written record as {@code recordJson}, which the delegate converts after
 * ServiceNow applied the change. On an engine without a JSON serializer (no Spin JSON) a long text
 * cannot be stored, and a failure after the write would make every job retry create another record.
 * Both operations are therefore refused before any request reaches ServiceNow (not even the token
 * request); a read still works.
 */
class EngineWithoutJsonSerializerTest {

    static final WireMockServer WIREMOCK =
            new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        WIREMOCK.start();
        ServiceNowPlugin plugin = new ServiceNowPlugin();
        plugin.setDefaultInstance("itsm");
        ServiceNowInstanceConfig tiny = Fixture.clientCredentials("http://localhost:" + WIREMOCK.port());
        tiny.setStringVariableLimit(10);
        plugin.setInstances(
                Map.of("itsm", Fixture.clientCredentials("http://localhost:" + WIREMOCK.port()), "tiny", tiny));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("sn-no-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:sn-no-spin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/sn-no-spin.bpmn")
                .deploy();
    }

    @AfterAll
    static void stop() {
        engine.close();
        WIREMOCK.stop();
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        Fixture.stubToken(WIREMOCK);
        WIREMOCK.resetRequests();
    }

    /** The variables of a call: one set that makes every operation a valid call. */
    private static Map<String, Object> variables(String operationText, String inst) {
        Map<String, Object> variables = new java.util.HashMap<>();
        variables.put("op", operationText);
        variables.put("inst", inst);
        variables.put("sysId", INCIDENT);
        variables.put("record", Map.of("short_description", "Printer down"));
        return variables;
    }

    private static void stubEveryOperation() {
        String record = "{\"result\":" + incident(INCIDENT, "INC0010001", "Printer down") + "}";
        WIREMOCK.stubFor(post(urlPathEqualTo(TABLE + "/incident")).willReturn(json(201, record)));
        WIREMOCK.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT)).willReturn(json(200, record)));
        WIREMOCK.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT)).willReturn(json(200, record)));
        WIREMOCK.stubFor(put(urlPathEqualTo(TABLE + "/incident/" + INCIDENT)).willReturn(json(200, record)));
        WIREMOCK.stubFor(delete(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                        .withStatus(204)));
        WIREMOCK.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .willReturn(json(200, "{\"result\":[" + incident(INCIDENT, "INC0010001", "Printer down") + "]}")));
        WIREMOCK.resetRequests();
    }

    private static void start(ServiceNowClient.Operation operation, String operationText, String inst) {
        engine.getRuntimeService().startProcessInstanceByKey("sn-no-spin", variables(operationText, inst));
    }

    /**
     * The class table: every operation of the client, on an engine without Spin. An operation that writes
     * is refused before any request (not even the token request); one that only reads is executed. A new
     * operation is picked up by {@code Operation.values()}, so it cannot be forgotten here.
     */
    @ParameterizedTest
    @EnumSource(ServiceNowClient.Operation.class)
    void everyWritingOperationIsRefusedAndEveryReadingOneExecuted(ServiceNowClient.Operation operation) {
        stubEveryOperation();
        String id = operation.name().toLowerCase(java.util.Locale.ROOT);
        if (operation.writes()) {
            // on the instance whose limit (10) is below any echoed text, so that delete is covered too
            assertThatThrownBy(() -> start(operation, id, "tiny"))
                    .hasStackTraceContaining("Refused the ServiceNow operation '" + id + "' before the call")
                    .hasStackTraceContaining("needs the Spin JSON serializer in the engine")
                    .hasStackTraceContaining("operaton-engine-plugin-spin")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        } else {
            start(operation, id, "itsm");
            assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();
        }
    }

    /** create and update hold the whole record, so they are refused at any limit. */
    @ParameterizedTest
    @ValueSource(strings = {"create", "update"})
    void aRecordWriteIsRefusedAtTheDefaultLimitToo(String id) {
        stubEveryOperation();
        assertThatThrownBy(() -> start(ServiceNowClient.Operation.CREATE, id, "itsm"))
                .hasStackTraceContaining("whose length is unknown before the call");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /**
     * delete echoes only the 32-character sys_id: with the default limit (2000) the result fits a string
     * variable and no serializer is needed, so the delete is executed; with a limit below 32 it is refused.
     */
    @Test
    void aDeleteIsExecutedWhenItsResultFitsAndRefusedWhenItDoesNot() {
        stubEveryOperation();
        start(ServiceNowClient.Operation.DELETE, "delete", "itsm");
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();

        WIREMOCK.resetRequests();
        assertThatThrownBy(() -> start(ServiceNowClient.Operation.DELETE, "delete", "tiny"))
                .hasStackTraceContaining("the string-variable-limit is only 10");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** The client trims the operation, so the guard must see the same operation: padding is no bypass. */
    @ParameterizedTest
    @ValueSource(strings = {" create", "create ", "\tcreate\n", " update "})
    void aPaddedOperationIsGuardedLikeThePlainOne(String padded) {
        stubEveryOperation();
        assertThatThrownBy(() -> start(ServiceNowClient.Operation.CREATE, padded, "itsm"))
                .hasStackTraceContaining("Refused the ServiceNow operation '" + padded.trim() + "'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** What the client does not accept as an operation is no write either: it fails, with no request. */
    @ParameterizedTest
    @ValueSource(strings = {"Create", "CREATE", "upsert"})
    void anUnknownOperationIsRejectedWithoutARequest(String unknown) {
        stubEveryOperation();
        assertThatThrownBy(() -> start(ServiceNowClient.Operation.CREATE, unknown, "itsm"))
                .hasStackTraceContaining("Unknown ServiceNow operation");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aReadStillWorksAndConvertsAfterTheCall() {
        stubEveryOperation();
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("sn-no-spin", variables("get", "itsm"));

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "snNumber"))
                .isEqualTo("INC0010001");
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();
    }
}
