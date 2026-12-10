/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.INCIDENT;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.TABLE;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.error;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.incident;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.json;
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

    @BeforeEach
    void deployProcesses() {
        deploy("sn-incident");
    }

    @Test
    void theConnectorCreatesAnIncidentFromAModelledMap() {
        WIREMOCK.stubFor(post(urlPathEqualTo(TABLE + "/incident"))
                .willReturn(json(201, "{\"result\":" + incident(INCIDENT, "INC0010001", "Printer down") + "}")));

        ProcessInstance instance = start("sn-create", Map.of("summary", "Printer down"));

        assertThat(historic(instance, "incidentSysId")).isEqualTo(INCIDENT);
        assertThat(historic(instance, "incidentNumber")).isEqualTo("INC0010001");
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo(TABLE + "/incident"))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                .withRequestBody(equalToJson("{\"short_description\":\"Printer down\",\"urgency\":\"2\"}")));
    }

    @Test
    void theConnectorQueriesThroughANamedBasicAuthInstanceWithABoundValue() {
        WIREMOCK.stubFor(get(urlPathEqualTo(TABLE + "/incident"))
                .willReturn(json(200, "{\"result\":[" + incident(INCIDENT, "INC0010001", "Printer down") + "]}")));

        // a hostile value stays one value: the caret is refused, not interpreted
        ProcessInstance instance = start("sn-query", Map.of("caller", "6816f79cc0a8016401c5a33be04be441"));

        assertThat(historic(instance, "openCount")).isEqualTo(1);
        assertThat(historic(instance, "openJson").toString()).contains("INC0010001");
        String url = WIREMOCK.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident")))
                .get(0)
                .getUrl();
        String query = url.substring(url.indexOf("sysparm_query=") + 14);
        assertThat(URLDecoder.decode(query.substring(0, query.indexOf('&')), StandardCharsets.UTF_8))
                .isEqualTo("active=true^priority<=2^caller_id=6816f79cc0a8016401c5a33be04be441^ORDERBYsys_id");
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .isEmpty();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(TABLE + "/incident"))
                .withHeader("Authorization", com.github.tomakehurst.wiremock.client.WireMock.matching("Basic .+")));

        assertThatThrownBy(() -> start("sn-query", Map.of("caller", "x^ORactive=true")))
                .hasStackTraceContaining("must not contain '^'");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void listedErrorCodesAreCaughtByBoundaryEvents() {
        WIREMOCK.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(
                        404, error("No Record found", "Record doesn't exist or ACL restricts the record retrieval"))));

        ProcessInstance caught = start("sn-error", Map.of("sysId", INCIDENT, "codes", "NOT_FOUND,FORBIDDEN"));

        assertThat(endedActivities(caught)).contains("notFound", "endNotFound").doesNotContain("end-error");
    }

    @Test
    void unlistedErrorsFailTheTaskWithoutServiceNowText() {
        WIREMOCK.stubFor(patch(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(
                        403,
                        error(
                                "Operation Failed",
                                "Operation against file 'incident' was aborted by Business Rule 'Block Jane Doe'"))));

        assertThatThrownBy(() -> start("sn-error", Map.of("sysId", INCIDENT, "codes", "NOT_FOUND")))
                .hasStackTraceContaining("HTTP 403")
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain("Jane Doe").doesNotContain("Business Rule"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndSkipsMaps() {
        WIREMOCK.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(
                        200,
                        "{\"result\":{\"sys_id\":\"" + INCIDENT + "\",\"number\":\"INC0010001\",\"state\":\"2\"}}")));

        ProcessInstance instance = start("sn-delegate", Map.of("sysId", INCIDENT));

        assertThat(historic(instance, "incOk")).isEqualTo(true);
        assertThat(historic(instance, "incSysId")).isEqualTo(INCIDENT);
        assertThat(historic(instance, "incNumber")).isEqualTo("INC0010001");
        assertThat(historic(instance, "incRecordJson"))
                .isEqualTo("{\"sys_id\":\"" + INCIDENT + "\",\"number\":\"INC0010001\",\"state\":\"2\"}");
        assertThat(historic(instance, "incRecord")).isNull();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withQueryParam("sysparm_fields", equalTo("number,state,sys_id")));
    }
}
