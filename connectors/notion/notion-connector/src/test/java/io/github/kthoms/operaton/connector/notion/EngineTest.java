/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.notion.Fixture.BLOCK;
import static io.github.kthoms.operaton.connector.notion.Fixture.DATABASE;
import static io.github.kthoms.operaton.connector.notion.Fixture.PAGE;
import static io.github.kthoms.operaton.connector.notion.Fixture.error;
import static io.github.kthoms.operaton.connector.notion.Fixture.json;
import static io.github.kthoms.operaton.connector.notion.Fixture.page;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connector and the delegate run from BPMN in an embedded engine against WireMock. */
class EngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("notion-test");
    }

    @Test
    void theConnectorCreatesAPageFromModelledPropertiesAndText() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/v1/pages"))
                .willReturn(json(200, page(PAGE, "Write the report", "Not started", 3))));

        ProcessInstance instance =
                start("notion-create", Map.of("title", "Write the report", "estimate", 3, "description", "Due friday"));

        assertThat(historic(instance, "newPageId")).isEqualTo(PAGE);
        assertThat(historic(instance, "newPageUrl")).isEqualTo("https://www.notion.so/" + PAGE.replace("-", ""));
        assertThat(historic(instance, "wasCreated")).isEqualTo(true);
        WIREMOCK.verify(
                postRequestedFor(urlPathEqualTo("/v1/pages"))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN))
                        .withHeader("Notion-Version", equalTo("2022-06-28"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"parent\":{\"database_id\":\"" + DATABASE + "\"},\"properties\":{"
                                                + "\"Name\":{\"title\":[{\"type\":\"text\",\"text\":{\"content\":\"Write the report\"}}]},"
                                                + "\"Estimate\":{\"number\":3}},\"children\":[{\"object\":\"block\",\"type\":\"paragraph\","
                                                + "\"paragraph\":{\"rich_text\":[{\"type\":\"text\",\"text\":{\"content\":\"Due friday\"}}]}}]}")));
    }

    @Test
    void theConnectorQueriesWithFilterSortsAndFlattensTheFields() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/v1/databases/" + DATABASE + "/query"))
                .willReturn(json(
                        200,
                        Fixture.list(
                                false,
                                null,
                                page(PAGE, "Write the report", "In progress", 3),
                                page("0e3a9b1c-1f0f-4c0e-8f33-0c7e0b3b7a11", "Review", "In progress", 5)))));

        ProcessInstance instance = start("notion-query", Map.of("status", "In progress"));

        assertThat(historic(instance, "openCount")).isEqualTo(2);
        assertThat(historic(instance, "openRows"))
                .isEqualTo("[{\"id\":\"" + PAGE + "\",\"url\":\"https://www.notion.so/" + PAGE.replace("-", "")
                        + "\",\"Name\":\"Write the report\",\"Status\":\"In progress\",\"Estimate\":3},"
                        + "{\"id\":\"0e3a9b1c-1f0f-4c0e-8f33-0c7e0b3b7a11\",\"url\":\"https://www.notion.so/"
                        + "0e3a9b1c1f0f4c0e8f330c7e0b3b7a11\",\"Name\":\"Review\",\"Status\":\"In progress\","
                        + "\"Estimate\":5}]");
        WIREMOCK.verify(
                postRequestedFor(urlPathEqualTo("/v1/databases/" + DATABASE + "/query"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"filter\":{\"property\":\"Status\",\"status\":{\"equals\":\"In progress\"}},"
                                                + "\"sorts\":[{\"property\":\"Estimate\",\"direction\":\"ascending\"}],\"page_size\":6}")));
    }

    @Test
    void listedErrorCodesAreCaughtByBoundaryEvents() {
        WIREMOCK.stubFor(patch(urlPathEqualTo("/v1/pages/" + PAGE))
                .willReturn(json(404, error(404, "object_not_found", "Could not find page with ID"))));

        ProcessInstance caught =
                start("notion-error", Map.of("pageId", PAGE, "codes", "OBJECT_NOT_FOUND,VALIDATION_ERROR"));

        assertThat(endedActivities(caught)).contains("notFound", "endNotFound").doesNotContain("end-error");
    }

    @Test
    void aValidationErrorIsCaughtByItsOwnBoundaryEvent() {
        WIREMOCK.stubFor(patch(urlPathEqualTo("/v1/pages/" + PAGE))
                .willReturn(json(400, error(400, "validation_error", "Status is expected to be status."))));

        ProcessInstance caught = start("notion-error", Map.of("pageId", PAGE, "codes", "VALIDATION_ERROR"));

        assertThat(endedActivities(caught)).contains("invalid", "endInvalid").doesNotContain("end-error");
    }

    @Test
    void unlistedErrorsFailTheTaskWithoutNotionText() {
        WIREMOCK.stubFor(patch(urlPathEqualTo("/v1/pages/" + PAGE))
                .willReturn(
                        json(400, error(400, "validation_error", "Estimate for customer Jane Doe is not a number."))));

        assertThatThrownBy(() -> start("notion-error", Map.of("pageId", PAGE, "codes", "OBJECT_NOT_FOUND")))
                .hasStackTraceContaining("HTTP 400 (validation_error)")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Jane Doe"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndSkipsMaps() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/v1/pages/" + PAGE))
                .willReturn(json(200, page(PAGE, "Write the report", "In progress", 3))));

        ProcessInstance instance = start("notion-delegate", Map.of("pageId", PAGE));

        assertThat(historic(instance, "pgOk")).isEqualTo(true);
        assertThat(historic(instance, "pgPageId")).isEqualTo(PAGE);
        assertThat(historic(instance, "pgArchived")).isEqualTo(false);
        assertThat(historic(instance, "pgRowJson"))
                .isEqualTo("{\"id\":\"" + PAGE + "\",\"url\":\"https://www.notion.so/" + PAGE.replace("-", "")
                        + "\",\"Name\":\"Write the report\",\"Estimate\":3}");
        assertThat(historic(instance, "pgPageJson").toString()).contains("\"object\":\"page\"");
        assertThat(historic(instance, "pgPage")).isNull();
        assertThat(historic(instance, "pgRow")).isNull();
    }

    @Test
    void theConnectorAppendsAParagraph() {
        WIREMOCK.stubFor(
                patch(urlPathEqualTo("/v1/blocks/" + PAGE + "/children")).willReturn(json(200, Fixture.blocks(BLOCK))));

        ProcessInstance instance = start("notion-append", Map.of("pageId", PAGE, "note", "Approved by finance"));

        assertThat(historic(instance, "appended")).isEqualTo(1);
        assertThat(historic(instance, "lastId")).isEqualTo(BLOCK);
        WIREMOCK.verify(patchRequestedFor(urlPathEqualTo("/v1/blocks/" + PAGE + "/children"))
                .withRequestBody(equalToJson("{\"children\":[{\"object\":\"block\",\"type\":\"paragraph\","
                        + "\"paragraph\":{\"rich_text\":[{\"type\":\"text\","
                        + "\"text\":{\"content\":\"Approved by finance\"}}]}}]}")));
    }
}
