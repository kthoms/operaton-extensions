/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.airtable.Fixture.ATTENDEES;
import static io.github.kthoms.operaton.connector.airtable.Fixture.json;
import static io.github.kthoms.operaton.connector.airtable.Fixture.record;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The delegate on the embedded engine: the result variables under the prefix and the long-text handling. */
class EngineDelegateTest extends AbstractEngineTest {

    static final String ADA = "recATTENDEE000001";
    static final String BOB = "recATTENDEE000002";
    static final String KEYNOTE = "recSESSION0000001";
    static final String SESSIONS = "/v0/" + Fixture.BASE + "/Sessions";

    @BeforeEach
    void deployProcesses() {
        deploy("airtable-delegate");
    }

    @Test
    void theDelegateStoresScalarResultsUnderThePrefix() {
        WIREMOCK.stubFor(patch(urlEqualTo(ATTENDEES))
                .willReturn(json(
                        200,
                        "{\"createdRecords\":[\"" + ADA + "\"],\"updatedRecords\":[],\"records\":[" + record(ADA, "{}")
                                + "]}")));

        ProcessInstance instance = start("at-delegate-upsert", Map.of());

        assertThat(historic(instance, "attendeeOk")).isEqualTo(true);
        assertThat(historic(instance, "attendeeOperation")).isEqualTo("upsert");
        assertThat(historic(instance, "attendeeStatus")).isEqualTo(200);
        assertThat(historic(instance, "attendeeRecordId")).isEqualTo(ADA);
        assertThat(historic(instance, "attendeeRecordIdsJson")).isEqualTo("[\"" + ADA + "\"]");
        assertThat(historic(instance, "attendeeRecordCount")).isEqualTo(1);
        assertThat(historic(instance, "attendeeCreated")).isEqualTo(true);
        assertThat(historic(instance, "attendeeCreatedRecordIdsJson")).isEqualTo("[\"" + ADA + "\"]");
        assertThat(historic(instance, "attendeeUpdatedRecordIdsJson")).isEqualTo("[]");
        // lists are stored only as their ...Json text
        assertThat(historicExists(instance, "attendeeRecordIds")).isFalse();
        assertThat(historicExists(instance, "attendeeCreatedRecordIds")).isFalse();
    }

    @Test
    void getStoresTheFieldsJsonAndKeepsTheMapOutOfTheVariables() {
        WIREMOCK.stubFor(get(urlEqualTo(SESSIONS + "/" + KEYNOTE))
                .willReturn(json(200, record(KEYNOTE, "{\"Name\":\"Keynote\",\"Capacity\":120}"))));

        ProcessInstance instance = start("at-delegate-get", Map.of("sessionId", KEYNOTE));

        assertThat(historic(instance, "airtableRecordId")).isEqualTo(KEYNOTE);
        assertThat(historic(instance, "airtableCreatedTime")).isEqualTo("2026-01-15T10:00:00.000Z");
        assertThat(historic(instance, "airtableFieldsJson")).isEqualTo("{\"Name\":\"Keynote\",\"Capacity\":120}");
        assertThat(historicExists(instance, "airtableFields")).isFalse();
    }

    @Test
    void deleteStoresTheDeletedIds() {
        WIREMOCK.stubFor(delete(urlPathEqualTo(ATTENDEES))
                .willReturn(json(
                        200,
                        "{\"records\":[{\"id\":\"" + ADA + "\",\"deleted\":true},{\"id\":\"" + BOB
                                + "\",\"deleted\":true}]}")));

        ProcessInstance instance = start("at-delegate-delete", Map.of("ids", ADA + "," + BOB));

        assertThat(historic(instance, "removedRecordIdsJson")).isEqualTo("[\"" + ADA + "\",\"" + BOB + "\"]");
        assertThat(historic(instance, "removedRecordCount")).isEqualTo(2);
        assertThat(historic(instance, "removedRecordId")).isNull();
        WIREMOCK.verify(
                1, deleteRequestedFor(urlEqualTo(ATTENDEES + "?records%5B%5D=" + ADA + "&records%5B%5D=" + BOB)));
    }

    @Test
    void aListResultOverTheLimitIsStoredAsAJsonValueAndReadsBackAsTheSameText() {
        WIREMOCK.stubFor(get(urlPathEqualTo(SESSIONS)).willReturn(json(200, listAnswer(40))));

        ProcessInstance instance = start("at-delegate-list", Map.of("account", "events", "maxRecords", 40));

        Object stored = historic(instance, "airtableRecordsJson");
        assertThat(stored).isInstanceOf(String.class);
        assertThat((String) stored).hasSizeGreaterThan(2000).startsWith("[{\"id\":\"recSESSION1000000\"");
        assertThat(historic(instance, "airtableRecordCount")).isEqualTo(40);
        assertThat(historic(instance, "airtableTruncated")).isEqualTo(false);
    }

    @Test
    void theWideAccountKeepsTheSameKindOfResultBelow4000AsAString() {
        WIREMOCK.stubFor(get(urlPathEqualTo(SESSIONS)).willReturn(json(200, listAnswer(30))));

        ProcessInstance instance = start("at-delegate-list", Map.of("account", "wide", "maxRecords", 30));

        assertThat((String) historic(instance, "airtableRecordsJson")).hasSizeBetween(2001, 4000);
    }

    @Test
    void anUnknownAccountFailsTheTaskNamingTheConfiguredOnes() {
        assertThatThrownBy(() -> start("at-delegate-list", Map.of("account", "nope", "maxRecords", 1)))
                .hasStackTraceContaining("Unknown Airtable account (parameter 'account'); configured: [events, wide]");
    }

    @Test
    void aCredentialOrEndpointNameAmongTheLocalInputsFailsTheTaskBeforeAnyRequest() {
        for (Map.Entry<String, String> process : Map.of("at-delegate-token", "token", "at-delegate-baseid", "baseId")
                .entrySet()) {
            assertThatThrownBy(() -> start(process.getKey(), Map.of()))
                    .as(process.getKey())
                    .hasStackTraceContaining("airtable get: parameter '" + process.getValue()
                            + "' is not accepted: credentials and endpoints are configuration")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("MARKER"));
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    private static boolean historicExists(ProcessInstance instance, String variable) {
        return engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName(variable)
                        .count()
                > 0;
    }

    /** {@code records} sessions of about 70 characters of JSON each. */
    private static String listAnswer(int records) {
        StringBuilder out = new StringBuilder("{\"records\":[");
        for (int i = 0; i < records; i++) {
            out.append(i > 0 ? "," : "")
                    .append(record("recSESSION" + (1000000 + i), "{\"Name\":\"Session " + i + "\"}"));
        }
        return out.append("]}").toString();
    }
}
