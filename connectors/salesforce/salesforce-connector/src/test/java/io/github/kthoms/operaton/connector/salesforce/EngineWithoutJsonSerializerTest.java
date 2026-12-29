/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": a write answers with a
 * record id of up to 18 characters, which the delegate converts after Salesforce applied the change. On
 * an engine without a JSON serializer (no Spin JSON) a text longer than the org's string-variable-limit
 * cannot be stored, and a failure after the write would make every job retry write again. Such a write
 * is therefore refused before any request reaches Salesforce (not even the token request); a read still
 * works, and a write whose result fits is executed.
 */
class EngineWithoutJsonSerializerTest {

    static final String ID = "00Q5g00000AAAAAAAA";

    static final WireMockServer WIREMOCK =
            new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        WIREMOCK.start();
        String base = "http://localhost:" + WIREMOCK.port();
        SalesforcePlugin plugin = new SalesforcePlugin();
        plugin.setDefaultOrg("crm");
        plugin.setOrgs(Map.of(
                "crm", Fixture.clientCredentials(base),
                "tiny", withLimit(base, 10),
                "limit18", withLimit(base, 18),
                "limit17", withLimit(base, 17)));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("sf-no-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:sf-no-spin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/sf-no-spin.bpmn")
                .deploy();
    }

    private static SalesforceOrgConfig withLimit(String base, int limit) {
        SalesforceOrgConfig config = Fixture.clientCredentials(base);
        config.setStringVariableLimit(limit);
        return config;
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
    private static Map<String, Object> variables(String operationText, String org) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("op", operationText);
        variables.put("org", org);
        variables.put("recordId", ID);
        variables.put("externalIdField", null);
        variables.put("externalId", null);
        variables.put("record", Map.of("Company", "Acme"));
        variables.put("soql", "SELECT Id FROM Lead");
        return variables;
    }

    /** Variables for an upsert: the external id replaces the record id. */
    private static Map<String, Object> upsertVariables(String operationText, String org) {
        Map<String, Object> variables = variables(operationText, org);
        variables.put("externalIdField", "Email__c");
        variables.put("externalId", "a@example.com");
        return variables;
    }

    private static void stubEveryOperation() {
        String saved = "{\"id\":\"" + ID + "\",\"success\":true,\"created\":true,\"errors\":[]}";
        WIREMOCK.stubFor(post(urlPathMatching(DATA + "/sobjects/Lead/")).willReturn(json(201, saved)));
        WIREMOCK.stubFor(patch(urlPathMatching(DATA + "/sobjects/Lead/" + ID)).willReturn(json(204, "")));
        WIREMOCK.stubFor(
                patch(urlPathMatching(DATA + "/sobjects/Lead/Email__c/.*")).willReturn(json(201, saved)));
        WIREMOCK.stubFor(delete(urlPathMatching(DATA + "/sobjects/Lead/" + ID)).willReturn(json(204, "")));
        WIREMOCK.stubFor(get(urlPathMatching(DATA + "/sobjects/Lead/" + ID))
                .willReturn(json(200, "{\"Id\":\"" + ID + "\",\"Company\":\"Acme\"}")));
        WIREMOCK.stubFor(get(urlPathMatching(DATA + "/query"))
                .willReturn(json(200, "{\"totalSize\":0,\"done\":true,\"records\":[]}")));
        WIREMOCK.resetRequests();
    }

    private static void start(String operationText, String org) {
        Map<String, Object> variables = "upsert".equals(operationText.trim())
                ? upsertVariables(operationText, org)
                : variables(operationText, org);
        engine.getRuntimeService().startProcessInstanceByKey("sf-no-spin", variables);
    }

    private static boolean requested() {
        return !WIREMOCK.findAll(anyRequest()).isEmpty();
    }

    private static com.github.tomakehurst.wiremock.matching.RequestPatternBuilder anyRequest() {
        return WireMock.anyRequestedFor(anyUrl());
    }

    @Test
    void theOperationsAreSplitIntoWritesAndReads() {
        assertThat(SalesforceClient.Operation.values())
                .filteredOn(SalesforceClient.Operation::writes)
                .extracting(Enum::name)
                .containsExactlyInAnyOrder("CREATE", "UPDATE", "UPSERT", "DELETE");
        for (SalesforceClient.Operation operation : SalesforceClient.Operation.values()) {
            assertThat(operation.writeResultLength())
                    .as(operation.name())
                    .isEqualTo(operation.writes() ? SalesforceClient.LONGEST_WRITE_TEXT : 0);
        }
        assertThat(SalesforceClient.LONGEST_WRITE_TEXT).isEqualTo(18);
        assertThat(SalesforceClient.writeResultLength(Map.of("operation", " create ")))
                .isEqualTo(18);
        assertThat(SalesforceClient.writeResultLength(Map.of("operation", "query")))
                .isZero();
    }

    /**
     * The class table: every operation of the client, on an engine without Spin. An operation that writes
     * is refused before any request (not even the token request) on an org whose limit is below the record
     * id; one that only reads is executed. A new operation is picked up by {@code Operation.values()}, so
     * it cannot be forgotten here.
     */
    @ParameterizedTest
    @EnumSource(SalesforceClient.Operation.class)
    void everyWritingOperationIsRefusedAndEveryReadingOneExecuted(SalesforceClient.Operation operation) {
        stubEveryOperation();
        String id = operation.name().toLowerCase(Locale.ROOT);
        if (operation.writes()) {
            assertThatThrownBy(() -> start(id, "tiny"))
                    .hasStackTraceContaining("Refused the Salesforce operation '" + id + "' before the call")
                    .hasStackTraceContaining("the result holds a text of 18 characters")
                    .hasStackTraceContaining("the string-variable-limit is only 10")
                    .hasStackTraceContaining("needs the Spin JSON serializer in the engine")
                    .hasStackTraceContaining("operaton-engine-plugin-spin")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 18 (at most 4000)");
            assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        } else {
            start(id, "crm");
            // a write mis-declared as a read would send a non-GET request to the data API
            List<com.github.tomakehurst.wiremock.verification.LoggedRequest> dataRequests =
                    WIREMOCK.findAll(anyRequest()).stream()
                            .filter(r -> r.getUrl().startsWith(DATA))
                            .toList();
            assertThat(dataRequests).as("data API requests of " + id).isNotEmpty();
            assertThat(dataRequests)
                    .as("every request of the read " + id + " is a GET")
                    .allSatisfy(r -> assertThat(r.getMethod().getName()).isEqualTo("GET"));
        }
    }

    /** At the default limit (2000) every write result fits a string variable: no serializer is needed. */
    @ParameterizedTest
    @EnumSource(SalesforceClient.Operation.class)
    void everyOperationIsExecutedAtTheDefaultLimitWithoutSpin(SalesforceClient.Operation operation) {
        stubEveryOperation();
        start(operation.name().toLowerCase(Locale.ROOT), "crm");
        assertThat(requested()).isTrue();
    }

    /** The result texts are at most 18 characters: a limit of 18 passes, 17 is refused. */
    @Test
    void aLimitOfExactlyTheLongestResultTextPassesAndOneBelowIsRefused() {
        stubEveryOperation();
        start("create", "limit18");
        assertThat(requested()).isTrue();

        WIREMOCK.resetRequests();
        assertThatThrownBy(() -> start("create", "limit17"))
                .hasStackTraceContaining("the string-variable-limit is only 17");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** The client trims the operation, so the guard must see the same operation: padding is no bypass. */
    @ParameterizedTest
    @ValueSource(strings = {" create", "create ", "\tcreate\n", " update ", " delete", "upsert "})
    void aPaddedOperationIsGuardedLikeThePlainOne(String padded) {
        stubEveryOperation();
        assertThatThrownBy(() -> start(padded, "tiny"))
                .hasStackTraceContaining("Refused the Salesforce operation '" + padded.trim() + "'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    /** What the client does not accept as an operation is no write either: it fails, with no request. */
    @ParameterizedTest
    @ValueSource(strings = {"Create", "CREATE", "insert"})
    void anUnknownOperationIsRejectedWithoutARequest(String unknown) {
        stubEveryOperation();
        assertThatThrownBy(() -> start(unknown, "tiny")).hasStackTraceContaining("Unknown Salesforce operation");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
