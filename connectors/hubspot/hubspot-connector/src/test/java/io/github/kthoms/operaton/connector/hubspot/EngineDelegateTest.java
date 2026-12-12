/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.contact;
import static io.github.kthoms.operaton.connector.hubspot.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The delegate from BPMN: result variables with a prefix, and results longer than the account's
 * {@code string-variable-limit} stored as JSON object values (Spin JSON) that read back as the same text.
 */
class EngineDelegateTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("hs-delegate");
    }

    @Test
    void theDelegateStoresScalarResultsUnderThePrefix() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/batch/upsert"))
                .willReturn(json(
                        200,
                        "{\"status\":\"COMPLETE\",\"results\":[{\"id\":\"101\",\"properties\":{},\"archived\":false,"
                                + "\"new\":true}]}")));

        ProcessInstance instance = start("hs-delegate-upsert", Map.of("email", "ada@example.com"));

        assertThat(historic(instance, "contactOk")).isEqualTo(true);
        assertThat(historic(instance, "contactOperation")).isEqualTo("upsert");
        assertThat(historic(instance, "contactId")).isEqualTo("101");
        assertThat(historic(instance, "contactCreated")).isEqualTo(true);
        assertThat(historic(instance, "contactStatus")).isEqualTo(200);
    }

    @Test
    void aSearchResultOverTheLimitIsStoredAsAJsonValueAndReadsBackAsTheSameText() {
        String answer = searchAnswer(40);
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search")).willReturn(json(200, answer)));

        ProcessInstance instance = start("hs-delegate-search", Map.of("account", "crm"));

        Object stored = historic(instance, "hubspotRecordsJson");
        assertThat(stored).isInstanceOf(String.class);
        assertThat((String) stored).hasSizeGreaterThan(2000).startsWith("[{\"id\":\"1000\"");
        assertThat(historic(instance, "hubspotRecordCount")).isEqualTo(40);
        assertThat(historic(instance, "hubspotTruncated")).isEqualTo(false);
    }

    @Test
    void theWideAccountKeepsTheSameResultBelow4000AsAString() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts/search")).willReturn(json(200, searchAnswer(10))));

        ProcessInstance instance = start("hs-delegate-search", Map.of("account", "wide"));

        assertThat((String) historic(instance, "hubspotRecordsJson")).hasSizeBetween(2001, 4000);
        assertThat(historic(instance, "hubspotRecordCount")).isEqualTo(10);
    }

    @Test
    void anUnknownAccountFailsTheTaskNamingTheConfiguredOnes() {
        assertThatThrownBy(() -> start("hs-delegate-search", Map.of("account", "nope")))
                .hasStackTraceContaining("Unknown HubSpot account (parameter 'account'); configured: [crm, wide]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void createStoresTheScalarResultsUnderThePrefixAndSendsTheMappedProperties() {
        WIREMOCK.stubFor(post(urlEqualTo("/crm/v3/objects/contacts")).willReturn(json(201, contact("101", "a@b.io"))));

        ProcessInstance instance = start("hs-delegate-create", Map.of("email", "ada@example.com"));

        assertThat(historic(instance, "createdOk")).isEqualTo(true);
        assertThat(historic(instance, "createdOperation")).isEqualTo("create");
        assertThat(historic(instance, "createdStatus")).isEqualTo(201);
        assertThat(historic(instance, "createdId")).isEqualTo("101");
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/crm/v3/objects/contacts"))
                        .withRequestBody(
                                equalToJson("{\"properties\":{\"email\":\"ada@example.com\",\"firstname\":\"Ada\"}}")));
    }

    @Test
    void updateStoresTheScalarResultsUnderThePrefix() {
        WIREMOCK.stubFor(
                patch(urlEqualTo("/crm/v3/objects/contacts/101")).willReturn(json(200, contact("101", "a@b.io"))));

        ProcessInstance instance = start("hs-delegate-update", Map.of("contactId", "101"));

        assertThat(historic(instance, "updatedOk")).isEqualTo(true);
        assertThat(historic(instance, "updatedOperation")).isEqualTo("update");
        assertThat(historic(instance, "updatedStatus")).isEqualTo(200);
        assertThat(historic(instance, "updatedId")).isEqualTo("101");
        WIREMOCK.verify(
                1,
                patchRequestedFor(urlEqualTo("/crm/v3/objects/contacts/101"))
                        .withRequestBody(equalToJson("{\"properties\":{\"jobtitle\":\"Analyst\"}}")));
    }

    @Test
    void getStoresTheDefaultPrefixVariablesAndKeepsTheMapOutOfTheVariables() {
        WIREMOCK.stubFor(get(urlEqualTo("/crm/v3/objects/contacts/101?properties=email"))
                .willReturn(json(200, contact("101", "ada@example.com"))));

        ProcessInstance instance = start("hs-delegate-get", Map.of("contactId", "101"));

        assertThat(historic(instance, "hubspotOk")).isEqualTo(true);
        assertThat(historic(instance, "hubspotOperation")).isEqualTo("get");
        assertThat(historic(instance, "hubspotStatus")).isEqualTo(200);
        assertThat(historic(instance, "hubspotId")).isEqualTo("101");
        assertThat(historic(instance, "hubspotCreatedAt")).isEqualTo("2026-01-15T10:00:00.000Z");
        assertThat(historic(instance, "hubspotUpdatedAt")).isEqualTo("2026-01-15T10:00:00.000Z");
        assertThat(historic(instance, "hubspotArchived")).isEqualTo(false);
        assertThat(historic(instance, "hubspotPropertiesJson"))
                .isEqualTo("{\"createdate\":\"2026-01-15T10:00:00.000Z\",\"email\":\"ada@example.com\","
                        + "\"hs_object_id\":\"101\",\"lastmodifieddate\":\"2026-01-15T10:00:00.000Z\"}");
        assertThat(historic(instance, "hubspotProperties")).isNull();
    }

    @Test
    void associateStoresTheIdsAndTheStatusUnderThePrefix() {
        WIREMOCK.stubFor(put(urlEqualTo("/crm/v4/objects/contacts/101/associations/default/companies/202"))
                .willReturn(json(200, "{\"fromObjectId\":101,\"toObjectId\":202}")));

        ProcessInstance instance = start("hs-delegate-associate", Map.of("contactId", "101", "companyId", "202"));

        assertThat(historic(instance, "assocOk")).isEqualTo(true);
        assertThat(historic(instance, "assocOperation")).isEqualTo("associate");
        assertThat(historic(instance, "assocStatus")).isEqualTo(200);
        assertThat(historic(instance, "assocFromId")).isEqualTo("101");
        assertThat(historic(instance, "assocToId")).isEqualTo("202");
    }

    @Test
    void aCredentialOrEndpointNameAmongTheLocalInputsFailsTheTaskBeforeAnyRequest() {
        for (Map.Entry<String, String> process : Map.of(
                        "hs-delegate-baseurl", "baseUrl", "hs-delegate-token", "accessToken")
                .entrySet()) {
            assertThatThrownBy(() -> start(process.getKey(), Map.of("email", "ada@example.com")))
                    .as(process.getKey())
                    .hasStackTraceContaining("hubspot create: parameter '" + process.getValue()
                            + "' is not accepted: credentials and endpoints are configuration");
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    private static String searchAnswer(int records) {
        StringBuilder out = new StringBuilder("{\"total\":" + records + ",\"results\":[");
        for (int i = 0; i < records; i++) {
            out.append(i > 0 ? "," : "").append(contact(String.valueOf(1000 + i), "contact" + i + "@example.com"));
        }
        return out.append("]}").toString();
    }
}
