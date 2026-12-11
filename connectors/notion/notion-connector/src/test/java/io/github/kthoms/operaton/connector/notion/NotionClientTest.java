/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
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
import static io.github.kthoms.operaton.connector.notion.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/** The Notion boundary: requests and answers in the documented shapes, against a real HTTP stub. */
class NotionClientTest {

    static final WireMockServer WIREMOCK =
            new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());

    NotionWorkspaceConfig config;
    Fixture.RecordingSleeper sleeper;
    NotionClient client;

    @BeforeAll
    static void start() {
        WIREMOCK.start();
    }

    @AfterAll
    static void stop() {
        WIREMOCK.stop();
    }

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        config = Fixture.workspace("http://localhost:" + WIREMOCK.port());
        sleeper = new Fixture.RecordingSleeper();
        client = Fixture.client(config, sleeper);
    }

    private static final String PAGES = "/v1/pages";
    private static final String QUERY = "/v1/databases/" + DATABASE + "/query";

    // --- requests ------------------------------------------------------------------------------

    @Test
    void everyRequestCarriesTheBearerTokenAndThePinnedVersion() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE)).willReturn(json(200, page(PAGE, "A", "Open", 1))));

        client.execute(params("operation", "getPage", "pageId", PAGE), true);

        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN))
                .withHeader("Notion-Version", equalTo("2022-06-28"))
                .withHeader("Accept", equalTo("application/json")));
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotRedirectTheTokenOrBypassValidation() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE)).willReturn(json(200, page(PAGE, "A", "Open", 1))));

        // a property refresh or setter call on the validated bean: an unchecked URL and another token
        config.setBaseUrl("http://attacker.example.test");
        config.setToken("secret_other");

        client.execute(params("operation", "getPage", "pageId", PAGE), true);

        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.TOKEN)));
    }

    @Test
    void theNotionVersionIsConfigurable() {
        config.setNotionVersion("2025-09-03");
        client = Fixture.client(config, sleeper);
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE)).willReturn(json(200, page(PAGE, "A", "Open", 1))));

        client.execute(params("operation", "getPage", "pageId", PAGE), true);

        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE))
                .withHeader("Notion-Version", equalTo("2025-09-03")));
    }

    @Test
    void createPageSendsTypedPropertiesAndPassesNotionObjectsThrough() {
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES)).willReturn(json(200, page(PAGE, "A", "Open", 1))));

        Map<String, Object> result = client.execute(
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params(
                                "Name", "Fix login",
                                "Estimate", "2.5",
                                "Done", "false",
                                "Tags", "bug, urgent",
                                "Due", java.time.LocalDate.of(2026, 3, 1),
                                "Link", "https://example.com/1",
                                "Owner", params("people", List.of(Map.of("id", "u1"))),
                                "Reviewer", null),
                        "propertyTypes",
                        params(
                                "Name", "title",
                                "Estimate", "number",
                                "Done", "checkbox",
                                "Tags", "multi_select",
                                "Due", "date",
                                "Link", "url",
                                "Reviewer", "select")),
                true);

        WIREMOCK.verify(postRequestedFor(urlPathEqualTo(PAGES))
                .withRequestBody(equalToJson("{\"parent\":{\"database_id\":\"" + DATABASE + "\"},\"properties\":{"
                        + "\"Name\":{\"title\":[{\"type\":\"text\",\"text\":{\"content\":\"Fix login\"}}]},"
                        + "\"Estimate\":{\"number\":2.5},\"Done\":{\"checkbox\":false},"
                        + "\"Tags\":{\"multi_select\":[{\"name\":\"bug\"},{\"name\":\"urgent\"}]},"
                        + "\"Due\":{\"date\":{\"start\":\"2026-03-01\"}},\"Link\":{\"url\":\"https://example.com/1\"},"
                        + "\"Owner\":{\"people\":[{\"id\":\"u1\"}]},\"Reviewer\":{\"select\":null}}}")));
        assertThat(result)
                .containsEntry("ok", true)
                .containsEntry("operation", "createPage")
                .containsEntry("status", 200)
                .containsEntry("created", true)
                .containsEntry("pageId", PAGE)
                .containsEntry("url", "https://www.notion.so/" + PAGE.replace("-", ""))
                .containsEntry("archived", false);
    }

    @Test
    void aTextOverTheRichTextLimitIsSplitIntoObjectsOfAtMost2000Characters() {
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES)).willReturn(json(200, page(PAGE, "A", "Open", 1))));
        String text = "a".repeat(2000) + "b".repeat(500);

        client.execute(
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Name", "x"),
                        "propertyTypes",
                        params("Name", "title"),
                        "text",
                        text),
                true);

        WIREMOCK.verify(postRequestedFor(urlPathEqualTo(PAGES))
                .withRequestBody(equalToJson("{\"parent\":{\"database_id\":\"" + DATABASE + "\"},\"properties\":{"
                        + "\"Name\":{\"title\":[{\"type\":\"text\",\"text\":{\"content\":\"x\"}}]}},"
                        + "\"children\":[{\"object\":\"block\",\"type\":\"paragraph\",\"paragraph\":{\"rich_text\":["
                        + "{\"type\":\"text\",\"text\":{\"content\":\"" + "a".repeat(2000) + "\"}},"
                        + "{\"type\":\"text\",\"text\":{\"content\":\"" + "b".repeat(500) + "\"}}]}}]}")));
    }

    @Test
    void updatePageSetsPropertiesAndArchives() {
        WIREMOCK.stubFor(patch(urlPathEqualTo(PAGES + "/" + PAGE.replace("-", "")))
                .willReturn(json(200, page(PAGE, "A", "Done", 1))));

        Map<String, Object> result = client.execute(
                params(
                        "operation", "updatePage",
                        "pageId", PAGE.replace("-", ""),
                        "properties", params("Status", "Done"),
                        "propertyTypes", params("Status", "status"),
                        "archived", "true"),
                true);

        WIREMOCK.verify(patchRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE.replace("-", "")))
                .withRequestBody(equalToJson(
                        "{\"properties\":{\"Status\":{\"status\":{\"name\":\"Done\"}}},\"archived\":true}")));
        assertThat(result).containsEntry("pageId", PAGE).containsEntry("operation", "updatePage");
    }

    @Test
    void getPageReturnsTheFullPageAndTheFlattenedRow() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(json(200, page(PAGE, "Fix login", "In progress", 8))));

        Map<String, Object> result = client.execute(
                params("operation", "getPage", "pageId", PAGE, "fields", List.of("Name", "Status", "Estimate")), true);

        assertThat(result.get("row"))
                .isEqualTo(params(
                        "id",
                        PAGE,
                        "url",
                        "https://www.notion.so/" + PAGE.replace("-", ""),
                        "Name",
                        "Fix login",
                        "Status",
                        "In progress",
                        "Estimate",
                        8L));
        assertThat((String) result.get("pageJson")).startsWith("{\"object\":\"page\",\"id\":\"" + PAGE + "\"");
        assertThat(result.get("page")).isInstanceOf(Map.class);
    }

    @Test
    void getPageRefusesAFieldWhoseTypeItCannotFlatten() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(json(
                        200,
                        "{\"object\":\"page\",\"id\":\"" + PAGE
                                + "\",\"archived\":false,\"properties\":{\"Owner\":{\"id\":\"o\",\"type\":\"people\","
                                + "\"people\":[]}}}")));

        assertThatThrownBy(
                        () -> client.execute(params("operation", "getPage", "pageId", PAGE, "fields", "Owner"), true))
                .isInstanceOf(NotionException.class)
                .hasMessageContaining("property 'Owner' has the type 'people'");
        assertThatThrownBy(
                        () -> client.execute(params("operation", "getPage", "pageId", PAGE, "fields", "Missing"), true))
                .isInstanceOf(NotionException.class)
                .hasMessageContaining("the page has no property 'Missing'");
    }

    @Test
    void queryDatabaseFollowsTheCursorAndKeepsFilterAndSorts() {
        String first = page(PAGE, "One", "Open", 1);
        String second = page("0e3a9b1c-1f0f-4c0e-8f33-0c7e0b3b7a11", "Two", "Open", 2);
        String third = page("11111111-1f0f-4c0e-8f33-0c7e0b3b7a11", "Three", "Open", 3);
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .withRequestBody(equalToJson("{\"filter\":{\"property\":\"Status\",\"status\":{\"equals\":\"Open\"}},"
                        + "\"sorts\":[{\"timestamp\":\"created_time\",\"direction\":\"descending\"}],\"page_size\":2}"))
                .willReturn(json(200, Fixture.list(true, "cursor-1", first, second))));
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .withRequestBody(equalToJson("{\"filter\":{\"property\":\"Status\",\"status\":{\"equals\":\"Open\"}},"
                        + "\"sorts\":[{\"timestamp\":\"created_time\",\"direction\":\"descending\"}],"
                        + "\"start_cursor\":\"cursor-1\",\"page_size\":2}"))
                .willReturn(json(200, Fixture.list(false, null, third))));
        config.setPageSize(2);
        client = Fixture.client(config, sleeper);

        Map<String, Object> result = client.execute(
                params(
                        "operation", "queryDatabase",
                        "databaseId", DATABASE,
                        "filter", "{\"property\":\"Status\",\"status\":{\"equals\":\"Open\"}}",
                        "sorts", "[{\"timestamp\":\"created_time\",\"direction\":\"descending\"}]",
                        "maxRecords", 10),
                true);

        assertThat(result).containsEntry("resultCount", 3).containsEntry("truncated", false);
        assertThat((List<?>) result.get("results")).hasSize(3);
        assertThat((String) result.get("resultsJson")).startsWith("[{\"object\":\"page\",\"id\":\"" + PAGE + "\"");
        assertThat(result).doesNotContainKeys("rows", "rowsJson");
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo(QUERY)));
    }

    @Test
    void queryDatabaseReportsATruncatedResultAtMaxRecords() {
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .willReturn(json(
                        200,
                        Fixture.list(
                                true,
                                "next",
                                page(PAGE, "One", "Open", 1),
                                page("0e3a9b1c-1f0f-4c0e-8f33-0c7e0b3b7a11", "Two", "Open", 2)))));

        Map<String, Object> result = client.execute(
                params("operation", "queryDatabase", "databaseId", DATABASE, "maxRecords", 1, "fields", "Name"), true);

        assertThat(result).containsEntry("resultCount", 1).containsEntry("truncated", true);
        assertThat(result.get("rowsJson"))
                .isEqualTo("[{\"id\":\"" + PAGE + "\",\"url\":\"https://www.notion.so/" + PAGE.replace("-", "")
                        + "\",\"Name\":\"One\"}]");
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(QUERY)).withRequestBody(equalToJson("{\"page_size\":2}")));
    }

    @Test
    void queryDatabaseFailsWhenNotionSaysThereIsMoreButNoCursor() {
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .willReturn(json(200, Fixture.list(true, null, page(PAGE, "One", "Open", 1)))));

        assertThatThrownBy(() -> client.execute(
                        params("operation", "queryDatabase", "databaseId", DATABASE, "maxRecords", 5), true))
                .isInstanceOf(NotionException.class)
                .hasMessageContaining("has_more but sent no next_cursor");
    }

    @Test
    void appendBlocksSendsParagraphsAndAGivenBlockObject() {
        WIREMOCK.stubFor(patch(urlPathEqualTo("/v1/blocks/" + BLOCK + "/children"))
                .willReturn(json(200, Fixture.blocks("aaaaaaaa-0000-4000-8000-000000000001", PAGE))));
        List<Object> given = List.of(Map.of(
                "object",
                "block",
                "type",
                "heading_2",
                "heading_2",
                Map.of("rich_text", List.of(Map.of("type", "text", "text", Map.of("content", "Notes"))))));

        Map<String, Object> result = client.execute(
                params("operation", "appendBlocks", "blockId", BLOCK, "text", "Hello", "children", given), true);

        WIREMOCK.verify(patchRequestedFor(urlPathEqualTo("/v1/blocks/" + BLOCK + "/children"))
                .withRequestBody(equalToJson("{\"children\":[{\"object\":\"block\",\"type\":\"paragraph\","
                        + "\"paragraph\":{\"rich_text\":[{\"type\":\"text\",\"text\":{\"content\":\"Hello\"}}]}},"
                        + "{\"object\":\"block\",\"type\":\"heading_2\",\"heading_2\":{\"rich_text\":[{\"type\":\"text\","
                        + "\"text\":{\"content\":\"Notes\"}}]}}]}")));
        assertThat(result).containsEntry("blockCount", 2).containsEntry("lastBlockId", PAGE);
    }

    // --- idempotency of createPage ---------------------------------------------------------------

    @Test
    void dedupeByReturnsTheExistingPageAndCreatesNothing() {
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .willReturn(json(200, Fixture.list(false, null, page(PAGE, "Order 4711", "Open", 1)))));

        Map<String, Object> result = client.execute(
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Name", "Order 4711"),
                        "propertyTypes",
                        params("Name", "title"),
                        "dedupeBy",
                        "Name"),
                true);

        assertThat(result).containsEntry("created", false).containsEntry("pageId", PAGE);
        WIREMOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo(QUERY))
                        .withRequestBody(
                                equalToJson(
                                        "{\"filter\":{\"property\":\"Name\",\"title\":{\"equals\":\"Order 4711\"}},\"page_size\":1}")));
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo(PAGES)));
    }

    @Test
    void dedupeByCreatesThePageWhenNoneMatches() {
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY)).willReturn(json(200, Fixture.list(false, null))));
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES)).willReturn(json(200, page(PAGE, "Order 4711", "Open", 1))));

        Map<String, Object> result = client.execute(
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Name", "Order 4711"),
                        "propertyTypes",
                        params("Name", "title"),
                        "dedupeBy",
                        "Name"),
                true);

        assertThat(result).containsEntry("created", true);
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(PAGES)));
    }

    @Test
    void dedupeByNeedsAPlainValueAndItsType() {
        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "createPage",
                                "databaseId",
                                DATABASE,
                                "properties",
                                params("Name", params("title", List.of())),
                                "dedupeBy",
                                "Name"),
                        true))
                .hasMessageContaining("'dedupeBy' names property 'Name', which needs a plain value");
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo(QUERY)));
    }

    // --- rate limits and retries ---------------------------------------------------------------

    @Test
    void aRateLimitedRequestWaitsRetryAfterAndRepeats() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "2")
                        .withHeader("Content-Type", "application/json")
                        .withBody(error(
                                429, "rate_limited", "You have been rate limited. Please try again in a few minutes.")))
                .willSetStateTo("second"));
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .inScenario("rate")
                .whenScenarioStateIs("second")
                .willReturn(json(200, page(PAGE, "A", "Open", 1))));

        Map<String, Object> result = client.execute(params("operation", "getPage", "pageId", PAGE), true);

        assertThat(result).containsEntry("pageId", PAGE);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
    }

    @Test
    void aRateLimitedWriteIsRepeatedToo() {
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES))
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withBody(error(429, "rate_limited", "slow down")))
                .willSetStateTo("second"));
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES))
                .inScenario("rate")
                .whenScenarioStateIs("second")
                .willReturn(json(200, page(PAGE, "A", "Open", 1))));

        Map<String, Object> result = client.execute(createParams(), true);

        assertThat(result).containsEntry("created", true);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(1));
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo(PAGES)));
    }

    @Test
    void aRetryAfterBeyondMaxRetryWaitFailsWithoutWaiting() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "60")
                        .withBody(error(429, "rate_limited", "slow down"))));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getError().code()).isEqualTo("rate_limited");
                    assertThat(e.getErrorCode()).isNull();
                    assertThat(e.getMessage())
                            .contains("HTTP 429 (rate_limited)")
                            .contains("asks to wait PT1M, more than max-retry-wait PT5S");
                });
        assertThat(sleeper.waits()).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
    }

    @Test
    void aPersistentRateLimitFailsAfterMaxRetries() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(aResponse().withStatus(429).withBody(error(429, "rate_limited", "slow down"))));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOf(NotionApiException.class)
                .hasMessageContaining("still failing after 3 retries");
        assertThat(sleeper.waits()).hasSize(3);
        WIREMOCK.verify(4, getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
    }

    @Test
    void aServerErrorIsNotRetriedForCreatePageButForUpdatePage() {
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES)).willReturn(json(502, error(502, "bad_gateway", "Bad gateway"))));
        assertThatThrownBy(() -> client.execute(createParams(), true))
                .isInstanceOf(NotionApiException.class)
                .hasMessageContaining("HTTP 502 (bad_gateway)");
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(PAGES)));

        WIREMOCK.stubFor(patch(urlPathEqualTo(PAGES + "/" + PAGE))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(503, error(503, "service_unavailable", "unavailable")))
                .willSetStateTo("up"));
        WIREMOCK.stubFor(patch(urlPathEqualTo(PAGES + "/" + PAGE))
                .inScenario("flaky")
                .whenScenarioStateIs("up")
                .willReturn(json(200, page(PAGE, "A", "Done", 1))));
        Map<String, Object> result =
                client.execute(params("operation", "updatePage", "pageId", PAGE, "archived", true), true);
        assertThat(result).containsEntry("pageId", PAGE);
        WIREMOCK.verify(2, patchRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
    }

    @Test
    void retryUnsafeOperationsAlsoRetriesCreatePage() {
        config.setRetryUnsafeOperations(true);
        client = Fixture.client(config, sleeper);
        WIREMOCK.stubFor(
                post(urlPathEqualTo(PAGES)).willReturn(json(503, error(503, "service_unavailable", "unavailable"))));

        assertThatThrownBy(() -> client.execute(createParams(), true)).isInstanceOf(NotionApiException.class);

        WIREMOCK.verify(4, postRequestedFor(urlPathEqualTo(PAGES)));
    }

    @Test
    void a529IsRepeatedForEveryOperationLikeA429() {
        // Notion request limits: "Retry 429 and 529 responses" for every method
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES))
                .inScenario("overload")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(529, error(529, "service_overload", "overloaded")))
                .willSetStateTo("up"));
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES))
                .inScenario("overload")
                .whenScenarioStateIs("up")
                .willReturn(json(200, page(PAGE, "A", "Open", 1))));

        Map<String, Object> result = client.execute(createParams(), true);

        assertThat(result).containsEntry("pageId", PAGE);
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo(PAGES)));
        assertThat(sleeper.waits()).hasSize(1);
    }

    @Test
    void aBlockedIntegrationIsNotRepeated() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(json(
                        429,
                        "{\"object\":\"error\",\"status\":429,\"code\":\"rate_limited\",\"message\":\"blocked\","
                                + "\"additional_data\":{\"rate_limit_reason\":\"public_api_request_blocked\"}}")));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getMessage()).contains("HTTP 429 (rate_limited)", "public_api_request_blocked");
                    assertThat(e.getError().rateLimitReason()).isEqualTo("public_api_request_blocked");
                });
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aWriteWithRetryGuidanceIsNeverRepeatedEvenWithRetryUnsafeOperations() {
        config.setRetryUnsafeOperations(true);
        client = Fixture.client(config, sleeper);
        String saved = "{\"object\":\"error\",\"status\":503,\"code\":\"service_unavailable\","
                + "\"message\":\"The change was saved, but the response could not be built in time.\","
                + "\"additional_data\":{\"retry_guidance\":[\"Read the object again to confirm the saved change.\","
                + "\"Do not repeat the write.\"],\"committed_resource_id\":\"" + PAGE + "\"}}";
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES)).willReturn(json(503, saved)));

        assertThatThrownBy(() -> client.execute(createParams(), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getMessage())
                            .contains("HTTP 503 (service_unavailable)", "committed resource " + PAGE)
                            .doesNotContain("response could not be built");
                    assertThat(e.getError().retryGuidance()).isTrue();
                    assertThat(e.getError().committedResourceId()).isEqualTo(PAGE);
                });
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(PAGES)));

        // the same answer to an idempotent read is still repeated
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE)).willReturn(json(503, saved)));
        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOf(NotionApiException.class);
        WIREMOCK.verify(4, getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
    }

    // --- errors ----------------------------------------------------------------------------------

    @Test
    void errorsKeepNotionTextOutOfTheMessageAndExposeCodeAndRequestId() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(json(404, error(404, "object_not_found", "Could not find page of customer Jane Doe"))));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getMessage())
                            .isEqualTo("Notion getPage " + PAGE + " (workspace 'team') failed with HTTP 404"
                                    + " (object_not_found)");
                    assertThat(e.getErrorCode()).isEqualTo("OBJECT_NOT_FOUND");
                    assertThat(e.getError().message()).contains("Jane Doe");
                    assertThat(e.getError().requestId()).isEqualTo("2c8fb5d1-6f6c-4a53-a0c5-2b1a4a1d3a57");
                    assertThat(e.getError().toString()).doesNotContain("Jane Doe");
                });
    }

    @Test
    void listedCodesBecomeBpmnErrorsAndEveryDocumentedBusinessCodeMaps() {
        Map<String, String> byNotionCode = Map.of(
                "validation_error", "VALIDATION_ERROR",
                "object_not_found", "OBJECT_NOT_FOUND",
                "restricted_resource", "RESTRICTED_RESOURCE",
                "conflict_error", "CONFLICT_ERROR");
        byNotionCode.forEach((notion, bpmn) -> {
            int status = switch (notion) {
                case "validation_error" -> 400;
                case "object_not_found" -> 404;
                case "restricted_resource" -> 403;
                default -> 409;
            };
            WIREMOCK.stubFor(
                    get(urlPathEqualTo(PAGES + "/" + PAGE)).willReturn(json(status, error(status, notion, "text"))));
            assertThatThrownBy(() -> client.execute(
                            params("operation", "getPage", "pageId", PAGE, "bpmnErrorCodes", bpmn), true))
                    .isInstanceOfSatisfying(
                            BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo(bpmn));
            // not listed: stays a technical failure
            assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                    .isInstanceOf(NotionApiException.class);
        });
    }

    @Test
    void technicalCodesCanNeverBeBpmnErrors() {
        assertThatThrownBy(() -> client.execute(
                        params("operation", "getPage", "pageId", PAGE, "bpmnErrorCodes", "UNAUTHORIZED"), true))
                .hasMessageContaining(
                        "may list only [CONFLICT_ERROR, OBJECT_NOT_FOUND, RESTRICTED_RESOURCE," + " VALIDATION_ERROR]");
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(json(401, error(401, "unauthorized", "API token is invalid."))));
        assertThatThrownBy(() -> client.execute(
                        params("operation", "getPage", "pageId", PAGE, "bpmnErrorCodes", "OBJECT_NOT_FOUND"), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getErrorCode()).isNull();
                    assertThat(e.getMessage()).contains("HTTP 401 (unauthorized)");
                });
    }

    @Test
    void anAnswerThatIsNotANotionErrorStillFailsWithItsStatus() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(aResponse().withStatus(404).withBody("<html>nope</html>")));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getError()).isNull();
                    assertThat(e.getErrorCode()).isNull();
                    assertThat(e.getMessage()).endsWith("failed with HTTP 404");
                });
    }

    @Test
    void theTokenNeverAppearsInATransportFailure() {
        config.setBaseUrl("http://localhost:1");
        client = Fixture.client(config, sleeper);

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOf(NotionException.class)
                .hasMessageContaining("Cannot call Notion getPage")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(Fixture.TOKEN));
    }

    // --- parameters ------------------------------------------------------------------------------

    @Test
    void invalidCallsAreRefusedBeforeAnyRequest() {
        Map<String, Map<String, Object>> invalid = new java.util.LinkedHashMap<>();
        invalid.put("Unknown Notion operation", params("operation", "deletePage"));
        invalid.put("parameter 'operation' is required", params());
        invalid.put("unknown parameter 'sysId'", params("operation", "getPage", "pageId", PAGE, "sysId", "x"));
        invalid.put(
                "parameter 'token' is not accepted",
                params("operation", "getPage", "pageId", PAGE, "token", "secret_x"));
        invalid.put(
                "parameter 'baseUrl' is not accepted",
                params("operation", "getPage", "pageId", PAGE, "baseUrl", "https://evil.example"));
        invalid.put("is not a Notion id", params("operation", "getPage", "pageId", "../users"));
        invalid.put("parameter 'pageId' is required", params("operation", "getPage"));
        invalid.put(
                "property 'Name' has a plain value: name its Notion type",
                params("operation", "createPage", "databaseId", DATABASE, "properties", params("Name", "x")));
        invalid.put(
                "names the unsupported type 'formula'",
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Name", "x"),
                        "propertyTypes",
                        params("Name", "formula")));
        invalid.put(
                "(number) needs a number",
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Estimate", "many"),
                        "propertyTypes",
                        params("Estimate", "number")));
        invalid.put("parameter 'properties' is required", params("operation", "createPage", "databaseId", DATABASE));
        invalid.put("nothing to update", params("operation", "updatePage", "pageId", PAGE));
        invalid.put("nothing to append", params("operation", "appendBlocks", "blockId", BLOCK));
        invalid.put(
                "parameter 'maxRecords' must be between 1 and 1000",
                params("operation", "queryDatabase", "databaseId", DATABASE, "maxRecords", 1001));
        invalid.put(
                "parameter 'filter' must be a map or a JSON object text",
                params("operation", "queryDatabase", "databaseId", DATABASE, "filter", "[1]"));
        invalid.put(
                "parameter 'archived' must be true or false",
                params("operation", "updatePage", "pageId", PAGE, "archived", "maybe"));
        invalid.forEach((message, parameters) -> assertThatThrownBy(() -> client.execute(parameters, true))
                .as(message)
                .isInstanceOf(NotionException.class)
                .hasMessageContaining(message));
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void notionsDocumentedLimitsAreCheckedBeforeTheRequest() {
        List<Object> tooMany = java.util.Collections.nCopies(101, Map.of("object", "block", "type", "divider"));
        assertThatThrownBy(() -> client.execute(
                        params("operation", "appendBlocks", "blockId", BLOCK, "children", tooMany), true))
                .hasMessageContaining("101 blocks, but Notion accepts at most 100");
        assertThatThrownBy(() -> client.execute(
                        params("operation", "appendBlocks", "blockId", BLOCK, "text", "x".repeat(200_001)), true))
                .hasMessageContaining("is longer than 200000 characters");
        List<Object> big = java.util.Collections.nCopies(
                100,
                Map.of(
                        "object",
                        "block",
                        "type",
                        "code",
                        "code",
                        Map.of("language", "plain text", "pad", "y".repeat(6000))));
        assertThatThrownBy(() ->
                        client.execute(params("operation", "appendBlocks", "blockId", BLOCK, "children", big), true))
                .hasMessageContaining("larger than 512000 bytes");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void theDelegateModeIgnoresUnknownLocalVariables() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE)).willReturn(json(200, page(PAGE, "A", "Open", 1))));

        Map<String, Object> result =
                client.execute(params("operation", "getPage", "pageId", PAGE, "resultPrefix", "x"), false);

        assertThat(result).containsEntry("pageId", PAGE);
    }

    @Test
    void writeResultLengthsAreFixedPerOperation() {
        assertThat(NotionClient.writeResultLength(params("operation", "getPage")))
                .isZero();
        assertThat(NotionClient.writeResultLength(params("operation", "queryDatabase")))
                .isZero();
        assertThat(NotionClient.writeResultLength(params("operation", " createPage ")))
                .isEqualTo(NotionClient.PAGE_RESULT_LENGTH);
        assertThat(NotionClient.writeResultLength(params("operation", "updatePage")))
                .isEqualTo(NotionClient.PAGE_RESULT_LENGTH);
        assertThat(NotionClient.writeResultLength(params("operation", "appendBlocks")))
                .isEqualTo(36);
    }

    private static Map<String, Object> createParams() {
        return params(
                "operation",
                "createPage",
                "databaseId",
                DATABASE,
                "properties",
                params("Name", "x"),
                "propertyTypes",
                params("Name", "title"));
    }
}
