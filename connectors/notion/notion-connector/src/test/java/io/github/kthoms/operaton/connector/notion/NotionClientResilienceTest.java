/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Adversarial cases of the Notion boundary: backoff, HTTP-date Retry-After, exhaustion, many matches, limits. */
class NotionClientResilienceTest {

    static final WireMockServer WIREMOCK =
            new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    private static final String PAGES = "/v1/pages";
    private static final String QUERY = "/v1/databases/" + DATABASE + "/query";
    private static final String CHILDREN = "/v1/blocks/" + BLOCK + "/children";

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

    @Test
    void withoutRetryAfterTheWaitIsTheBoundedExponentialBackoffWithJitter() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(aResponse().withStatus(429).withBody(error(429, "rate_limited", "slow"))));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOf(NotionApiException.class);

        List<Duration> waits = sleeper.waits();
        assertThat(waits).hasSize(3);
        // retry-delay 10 ms doubling, plus up to 25 % jitter
        long base = 10;
        for (int i = 0; i < waits.size(); i++) {
            long min = base << i;
            assertThat(waits.get(i).toMillis()).isBetween(min, (long) Math.ceil(min * 1.25));
        }
    }

    @Test
    void aRetryAfterHttpDateIsHonouredAgainstTheClock() {
        Instant now = Instant.parse("2026-03-01T12:00:00Z");
        client = new NotionRegistry(Map.of("team", config), null, sleeper, Clock.fixed(now, ZoneOffset.UTC))
                .workspace("team");
        String date =
                DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(3).atOffset(ZoneOffset.UTC));
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .inScenario("date")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", date)
                        .withBody(error(429, "rate_limited", "slow")))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .inScenario("date")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, page(PAGE, "A", "Open", 1))));

        client.execute(params("operation", "getPage", "pageId", PAGE), true);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void aPersistentServerErrorOfAReadFailsAfterMaxRetries() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PAGES + "/" + PAGE))
                .willReturn(json(503, error(503, "service_unavailable", "down"))));

        assertThatThrownBy(() -> client.execute(params("operation", "getPage", "pageId", PAGE), true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getMessage()).contains("still failing after 3 retries");
                });
        WIREMOCK.verify(4, getRequestedFor(urlPathEqualTo(PAGES + "/" + PAGE)));
        assertThat(sleeper.waits()).hasSize(3);
    }

    @Test
    void aQueryIsRetriedAfterAServerErrorAndKeepsItsBody() {
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .inScenario("q")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(504, error(504, "gateway_timeout", "slow")))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .inScenario("q")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, Fixture.list(false, null, page(PAGE, "A", "Open", 1)))));

        Map<String, Object> result = client.execute(
                params(
                        "operation",
                        "queryDatabase",
                        "databaseId",
                        DATABASE,
                        "filter",
                        params("property", "Status", "status", params("equals", "Open"))),
                true);

        assertThat(result).containsEntry("resultCount", 1);
        WIREMOCK.verify(
                2,
                postRequestedFor(urlPathEqualTo(QUERY))
                        .withRequestBody(
                                equalToJson(
                                        "{\"filter\":{\"property\":\"Status\",\"status\":{\"equals\":\"Open\"}},\"page_size\":100}")));
    }

    @Test
    void aValidationErrorOnWriteIsNotRetriedAndWithoutListedCodeIsATechnicalFailure() {
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES))
                .willReturn(json(400, error(400, "validation_error", "Name is expected to be title."))));

        assertThatThrownBy(() -> client.execute(
                        params(
                                "operation",
                                "createPage",
                                "databaseId",
                                DATABASE,
                                "properties",
                                params("Name", "x"),
                                "propertyTypes",
                                params("Name", "title")),
                        true))
                .isInstanceOfSatisfying(NotionApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessage()).doesNotContain("Name is expected");
                });
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(PAGES)));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void dedupeByWithManyMatchesReturnsTheFirstAndAsksForOne() {
        String other = "11111111-2222-3333-4444-555555555555";
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .willReturn(json(
                        200, Fixture.list(true, "c1", page(PAGE, "T-1", "Open", 1), page(other, "T-1", "Open", 2)))));

        Map<String, Object> result = client.execute(
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Name", "T-1"),
                        "propertyTypes",
                        params("Name", "title"),
                        "dedupeBy",
                        "Name"),
                true);

        assertThat(result).containsEntry("created", false).containsEntry("pageId", PAGE);
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo(PAGES)));
    }

    @Test
    void aRateLimitedDedupeQueryIsRepeatedBeforeThePageIsCreatedOnce() {
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .inScenario("d")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withBody(error(429, "rate_limited", "slow")))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post(urlPathEqualTo(QUERY))
                .inScenario("d")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, Fixture.list(false, null))));
        WIREMOCK.stubFor(post(urlPathEqualTo(PAGES)).willReturn(json(200, page(PAGE, "T-2", "Open", 1))));

        Map<String, Object> result = client.execute(
                params(
                        "operation",
                        "createPage",
                        "databaseId",
                        DATABASE,
                        "properties",
                        params("Name", "T-2"),
                        "propertyTypes",
                        params("Name", "title"),
                        "dedupeBy",
                        "Name"),
                true);

        assertThat(result).containsEntry("created", true);
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo(QUERY)));
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(PAGES)));
    }

    @Test
    void appendBlocksTakesExactly100ChildrenAndRefuses101BeforeTheRequest() {
        WIREMOCK.stubFor(patch(urlPathEqualTo(CHILDREN)).willReturn(json(200, Fixture.blocks(BLOCK))));

        client.execute(params("operation", "appendBlocks", "blockId", BLOCK, "children", children(100)), true);
        WIREMOCK.verify(1, patchRequestedFor(urlPathEqualTo(CHILDREN)));

        assertThatThrownBy(() -> client.execute(
                        params("operation", "appendBlocks", "blockId", BLOCK, "children", children(101)), true))
                .isInstanceOf(NotionException.class)
                .hasMessageContaining("100");
        WIREMOCK.verify(1, patchRequestedFor(urlPathEqualTo(CHILDREN)));
    }

    @Test
    void textPlusChildrenCountsAgainstTheBlockLimit() {
        assertThatThrownBy(() -> client.execute(
                        params("operation", "appendBlocks", "blockId", BLOCK, "text", "x", "children", children(100)),
                        true))
                .isInstanceOf(NotionException.class)
                .hasMessageContaining("100");
        WIREMOCK.verify(0, patchRequestedFor(urlPathEqualTo(CHILDREN)));
    }

    @Test
    void aTextOfExactly2000CharactersStaysOneRichTextObjectAnd2001SplitsInTwo() {
        WIREMOCK.stubFor(patch(urlPathEqualTo(CHILDREN)).willReturn(json(200, Fixture.blocks(BLOCK))));

        client.execute(params("operation", "appendBlocks", "blockId", BLOCK, "text", "a".repeat(2000)), true);
        client.execute(params("operation", "appendBlocks", "blockId", BLOCK, "text", "b".repeat(2001)), true);

        var bodies = WIREMOCK.findAll(patchRequestedFor(urlPathEqualTo(CHILDREN)));
        assertThat(bodies).hasSize(2);
        assertThat(countOccurrences(bodies.get(0).getBodyAsString(), "\"content\""))
                .isEqualTo(1);
        assertThat(countOccurrences(bodies.get(1).getBodyAsString(), "\"content\""))
                .isEqualTo(2);
        assertThat(bodies.get(1).getBodyAsString())
                .contains("b".repeat(2000) + "\"")
                .contains("\"b\"");
    }

    @Test
    void nullAndEmptyInputsAreRefusedBeforeAnyRequest() {
        List<Map<String, Object>> calls = new ArrayList<>();
        calls.add(params("operation", "getPage", "pageId", null));
        calls.add(params("operation", "getPage", "pageId", ""));
        calls.add(params("operation", "appendBlocks", "blockId", BLOCK, "text", ""));
        calls.add(params("operation", "appendBlocks", "blockId", BLOCK, "children", List.of()));
        calls.add(params("operation", "createPage", "databaseId", DATABASE, "properties", Map.of()));
        for (Map<String, Object> call : calls) {
            assertThatThrownBy(() -> client.execute(call, true)).isInstanceOf(NotionException.class);
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    private static List<Object> children(int n) {
        List<Object> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(params("object", "block", "type", "paragraph", "paragraph", params("rich_text", List.of())));
        }
        return list;
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        for (int i = text.indexOf(token); i >= 0; i = text.indexOf(token, i + token.length())) {
            count++;
        }
        return count;
    }
}
