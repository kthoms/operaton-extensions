/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connector and the delegate run from BPMN in an embedded engine against WireMock. */
class EngineTest extends AbstractEngineTest {

    private static final String LEAD = "00Q5g00000AbCdEEAV";

    @BeforeEach
    void deployProcesses() {
        deploy("sf-upsert", "sf-query", "sf-error", "sf-delegate");
    }

    @Test
    void theConnectorUpsertsALeadFromAModelledMap() {
        WIREMOCK.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/F-1001"))
                .willReturn(json(201, "{\"id\":\"" + LEAD + "\",\"success\":true,\"errors\":[],\"created\":true}")));

        ProcessInstance instance = start(
                "sf-upsert",
                Map.of("formId", "F-1001", "lastName", "Lovelace", "company", "Analytical Engines", "employees", 12));

        assertThat(historic(instance, "leadId")).isEqualTo(LEAD);
        assertThat(historic(instance, "leadCreated")).isEqualTo(true);
        WIREMOCK.verify(patchRequestedFor(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/F-1001"))
                .withRequestBody(equalToJson(
                        "{\"LastName\":\"Lovelace\",\"Company\":\"Analytical Engines\",\"NumberOfEmployees\":12}")));
    }

    @Test
    void theConnectorQueriesWithBoundProcessVariables() {
        WIREMOCK.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(
                        200,
                        "{\"totalSize\":1,\"done\":true,\"records\":[{\"attributes\":{\"type\":\"Contact\"},"
                                + "\"Id\":\"0035g00000AbCdEAAZ\",\"Email\":\"ada@example.com\"}]}")));

        ProcessInstance instance =
                start("sf-query", Map.of("accountId", "0015g00000AbCdEAAZ", "email", "ada@example.com' OR Email != '"));

        assertThat(historic(instance, "contactCount")).isEqualTo(1);
        assertThat(historic(instance, "contactsJson"))
                .isEqualTo("[{\"Id\":\"0035g00000AbCdEAAZ\",\"Email\":\"ada@example.com\"}]");
        String url = WIREMOCK.findAll(getRequestedFor(urlPathEqualTo(DATA + "/query")))
                .get(0)
                .getUrl();
        assertThat(URLDecoder.decode(url.substring(url.indexOf("q=") + 2), StandardCharsets.UTF_8))
                .isEqualTo("SELECT Id, Email FROM Contact WHERE AccountId = '0015g00000AbCdEAAZ'"
                        + " AND Email = 'ada@example.com\\' OR Email != \\''");
    }

    @Test
    void listedErrorCodesAreCaughtByBoundaryEvents() {
        WIREMOCK.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/" + LEAD))
                .willReturn(json(
                        400,
                        "[{\"message\":\"Status cannot change while the lead is on hold\","
                                + "\"errorCode\":\"FIELD_CUSTOM_VALIDATION_EXCEPTION\",\"fields\":[]}]")));

        ProcessInstance caught =
                start("sf-error", Map.of("leadId", LEAD, "codes", "NOT_FOUND,FIELD_CUSTOM_VALIDATION_EXCEPTION"));

        assertThat(endedActivities(caught)).contains("invalid", "endInvalid").doesNotContain("end", "endNotFound");
    }

    @Test
    void unlistedErrorsFailTheTaskWithoutSalesforceText() {
        WIREMOCK.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/" + LEAD))
                .willReturn(json(
                        400,
                        "[{\"message\":\"Status cannot change while the lead is on hold\","
                                + "\"errorCode\":\"FIELD_CUSTOM_VALIDATION_EXCEPTION\",\"fields\":[]}]")));

        assertThatThrownBy(() -> start("sf-error", Map.of("leadId", LEAD, "codes", "NOT_FOUND")))
                .hasStackTraceContaining("HTTP 400 (FIELD_CUSTOM_VALIDATION_EXCEPTION)")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("on hold"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndSkipsMaps() {
        WIREMOCK.stubFor(get(urlEqualTo(DATA + "/sobjects/Lead/" + LEAD + "?fields=Id,Rating"))
                .willReturn(
                        json(200, "{\"attributes\":{\"type\":\"Lead\"},\"Id\":\"" + LEAD + "\",\"Rating\":\"Hot\"}")));

        ProcessInstance instance = start("sf-delegate", Map.of("leadId", LEAD));

        assertThat(historic(instance, "leadOk")).isEqualTo(true);
        assertThat(historic(instance, "leadId")).isEqualTo(LEAD);
        assertThat(historic(instance, "leadRecordJson")).isEqualTo("{\"Id\":\"" + LEAD + "\",\"Rating\":\"Hot\"}");
        assertThat(historic(instance, "leadRecord")).isNull();
    }
}
