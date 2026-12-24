/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Every operation against WireMock for Confluence Cloud (REST API v2 for pages and comments, v1 for search and
 * attachments, basic authentication) and for a Data Center with a context path (REST API below
 * {@code /confluence/rest/api}, bearer authentication), with the exact requests Confluence receives.
 */
class ConfluenceActionTest extends WireMockSupport {

    private static final String CLOUD_V2 = "/wiki/api/v2";
    private static final String CLOUD_V1 = "/wiki/rest/api";
    private static final String DC = "/confluence/rest/api";

    private final ConfluenceInstanceRegistry registry = new ConfluenceInstanceRegistry(TestInstances.all(), "cloud");

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return parameters;
    }

    private Map<String, Object> run(ConfluenceAction action, Object... keysAndValues) {
        return action.execute(registry, params(keysAndValues), true);
    }

    private static String cloudPage(int version, String title, String body) {
        return "{\"id\":\"4711\",\"status\":\"current\",\"title\":\"" + title + "\",\"spaceId\":\"98\","
                + "\"parentId\":\"12\",\"version\":{\"number\":" + version + "},"
                + "\"body\":{\"storage\":{\"representation\":\"storage\",\"value\":\"" + body + "\"}},"
                + "\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/" + title
                + "\",\"base\":\"https://elsewhere.test/wiki\"}}";
    }

    private static String dcPage(int version, String title, String body) {
        return "{\"id\":\"4711\",\"type\":\"page\",\"status\":\"current\",\"title\":\"" + title + "\","
                + "\"space\":{\"key\":\"DOC\"},\"ancestors\":[{\"id\":\"1\"},{\"id\":\"12\"}],"
                + "\"version\":{\"number\":" + version + "},"
                + "\"body\":{\"storage\":{\"value\":\"" + body + "\"}},"
                + "\"_links\":{\"webui\":\"/display/DOC/" + title + "\"}}";
    }

    // --- create ----------------------------------------------------------------------------------

    @Test
    void createPageOnCloudResolvesTheSpaceKeyAndSendsStorageFormatWithBasicAuthentication() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V2 + "/spaces"))
                .withQueryParam("keys", equalTo("DOC"))
                .willReturn(okJson("{\"results\":[{\"id\":\"98\",\"key\":\"DOC\"}]}")));
        WIREMOCK.stubFor(post(CLOUD_V2 + "/pages")
                .willReturn(okJson(cloudPage(1, "Release", "x")).withStatus(200)));

        Map<String, Object> result = run(
                ConfluenceAction.CREATE_PAGE,
                "space",
                "DOC",
                "title",
                "Release",
                "body",
                "<p>Notes</p>",
                "bodyFormat",
                "storage",
                "parentId",
                "12");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD_V2 + "/pages"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC))
                .withHeader("Content-Type", WireMock.equalToIgnoreCase("application/json; charset=utf-8"))
                .withRequestBody(equalToJson("""
                        {"spaceId":"98","status":"current","title":"Release","parentId":"12",
                         "body":{"representation":"storage","value":"<p>Notes</p>"}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("pageId", "4711")
                .containsEntry("title", "Release")
                .containsEntry("version", 1L)
                // the host is the configured one, never the one the answer names
                .containsEntry("pageUrl", TestInstances.base() + "/wiki/spaces/DOC/pages/4711/Release");
    }

    @Test
    void createPageOnCloudWithANumericSpaceIdDoesNotLookTheSpaceUp() {
        WIREMOCK.stubFor(post(CLOUD_V2 + "/pages").willReturn(okJson(cloudPage(1, "T", "x"))));

        run(ConfluenceAction.CREATE_PAGE, "space", "98", "title", "T");

        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo(CLOUD_V2 + "/spaces")));
        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD_V2 + "/pages"))
                .withRequestBody(equalToJson(
                        "{\"spaceId\":\"98\",\"body\":{\"representation\":\"storage\",\"value\":\"\"}}", true, true)));
    }

    @Test
    void createPageOnCloudFailsForAnUnknownSpaceKey() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V2 + "/spaces")).willReturn(okJson("{\"results\":[]}")));

        assertThatThrownBy(() -> run(ConfluenceAction.CREATE_PAGE, "space", "NOPE", "title", "T"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessage("confluence-create-page on Confluence instance 'cloud': The space key given to the call"
                        + " matches no space of the instance");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo(CLOUD_V2 + "/pages")));
    }

    @Test
    void createPageOnDataCenterSendsTheContentResourceWithBearerAuthenticationAndTheContextPath() {
        WIREMOCK.stubFor(post(DC + "/content").willReturn(okJson(dcPage(1, "Release", "x"))));

        Map<String, Object> result = run(
                ConfluenceAction.CREATE_PAGE,
                "instance",
                "dc",
                "space",
                "DOC",
                "title",
                "Release",
                "body",
                "Line one\nLine <two>\n\nSecond & last",
                "bodyFormat",
                "text",
                "parentId",
                "12");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/content"))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.PAT))
                .withRequestBody(equalToJson("""
                        {"type":"page","title":"Release","space":{"key":"DOC"},"ancestors":[{"id":"12"}],
                         "body":{"storage":{"representation":"storage",
                           "value":"<p>Line one<br/>Line &lt;two&gt;</p><p>Second &amp; last</p>"}}}
                        """, false, false)));
        assertThat(result).containsEntry("pageId", "4711").containsEntry("version", 1L);
        assertThat(result.get("pageUrl")).isEqualTo(TestInstances.base() + "/confluence/display/DOC/Release");
    }

    @Test
    void createPageRequiresSpaceAndTitleAndRejectsAnUnknownBodyFormat() {
        assertThatThrownBy(() -> run(ConfluenceAction.CREATE_PAGE, "title", "T"))
                .hasMessage("confluence-create-page: parameter 'space' is required");
        assertThatThrownBy(() -> run(ConfluenceAction.CREATE_PAGE, "space", "DOC"))
                .hasMessage("confluence-create-page: parameter 'title' is required");
        assertThatThrownBy(() -> run(
                        ConfluenceAction.CREATE_PAGE, "space", "DOC", "title", "T", "body", "x", "bodyFormat", "wiki"))
                .hasMessageContaining("'bodyFormat' must be 'storage' or 'text'");
        assertThatThrownBy(() -> run(ConfluenceAction.CREATE_PAGE, "space", "../x", "title", "T"))
                .hasMessageContaining("not a space key");
        assertThatThrownBy(() -> run(ConfluenceAction.CREATE_PAGE, "space", "DOC", "title", "T", "parentId", "1/2"))
                .hasMessageContaining("not a numeric page id");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // --- get -------------------------------------------------------------------------------------

    @Test
    void getPageOnCloudReadsTheStorageBody() {
        WIREMOCK.stubFor(get(urlEqualTo(CLOUD_V2 + "/pages/4711?body-format=storage"))
                .willReturn(okJson(cloudPage(5, "Release", "<p>Notes</p>"))));

        Map<String, Object> result = run(ConfluenceAction.GET_PAGE, "pageId", "4711");

        assertThat(result)
                .containsEntry("pageId", "4711")
                .containsEntry("title", "Release")
                .containsEntry("status", "current")
                .containsEntry("version", 5L)
                .containsEntry("spaceId", "98")
                .containsEntry("parentId", "12")
                .containsEntry("body", "<p>Notes</p>")
                .containsEntry("pageUrl", TestInstances.base() + "/wiki/spaces/DOC/pages/4711/Release");
    }

    @Test
    void getPageOnDataCenterExpandsBodyVersionSpaceAndAncestors() {
        WIREMOCK.stubFor(get(urlPathEqualTo(DC + "/content/4711"))
                .withQueryParam("expand", equalTo("body.storage,version,space,ancestors"))
                .willReturn(okJson(dcPage(2, "Release", "<p>x</p>"))));

        Map<String, Object> result = run(ConfluenceAction.GET_PAGE, "instance", "dc", "pageId", "4711");

        assertThat(result)
                .containsEntry("version", 2L)
                .containsEntry("spaceKey", "DOC")
                .containsEntry("parentId", "12")
                .containsEntry("body", "<p>x</p>")
                .doesNotContainKey("spaceId");
    }

    @Test
    void getPageFailsLoudlyForAnAnswerWithoutAVersionOrLinks() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V2 + "/pages/4711"))
                .willReturn(okJson("{\"id\":\"4711\",\"title\":\"T\",\"status\":\"current\",\"spaceId\":\"1\"}")));

        assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "pageId", "4711"))
                .hasMessage("confluence-get-page on Confluence instance 'cloud' (page 4711): Confluence answered the"
                        + " page without 'version.number'");
    }

    // --- update ----------------------------------------------------------------------------------

    @Test
    void updatePageOnCloudReadsTheCurrentVersionAndIncrementsIt() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V2 + "/pages/4711"))
                .willReturn(okJson(cloudPage(5, "Old title", "<p>old</p>"))));
        WIREMOCK.stubFor(put(CLOUD_V2 + "/pages/4711").willReturn(okJson(cloudPage(6, "New title", "<p>new</p>"))));

        Map<String, Object> result = run(
                ConfluenceAction.UPDATE_PAGE,
                "pageId",
                "4711",
                "title",
                "New title",
                "body",
                "<p>new</p>",
                "bodyFormat",
                "storage",
                "versionMessage",
                "Updated by the release process");

        WIREMOCK.verify(
                putRequestedFor(urlEqualTo(CLOUD_V2 + "/pages/4711")).withRequestBody(equalToJson("""
                        {"id":"4711","status":"current","title":"New title",
                         "body":{"representation":"storage","value":"<p>new</p>"},
                         "version":{"number":6,"message":"Updated by the release process"}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("pageId", "4711")
                .containsEntry("version", 6L)
                .containsEntry("updated", true);
    }

    @Test
    void updatePageKeepsTheTitleOrTheBodyThatWasNotGiven() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo(CLOUD_V2 + "/pages/4711")).willReturn(okJson(cloudPage(5, "Kept", "<p>kept</p>"))));
        WIREMOCK.stubFor(put(CLOUD_V2 + "/pages/4711").willReturn(okJson(cloudPage(6, "Kept", "<p>new</p>"))));

        run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711", "body", "<p>new</p>", "bodyFormat", "storage");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(CLOUD_V2 + "/pages/4711"))
                .withRequestBody(equalToJson(
                        "{\"title\":\"Kept\",\"body\":{\"value\":\"<p>new</p>\"},\"version\":{\"number\":6}}",
                        true,
                        true)));
    }

    @Test
    void updatePageWithTheExpectedVersionTitleAndBodyMakesNoReadAtAll() {
        WIREMOCK.stubFor(put(CLOUD_V2 + "/pages/4711").willReturn(okJson(cloudPage(8, "T", "x"))));

        run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711", "title", "T", "body", "<p>b</p>", "version", 7);

        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo(CLOUD_V2 + "/pages/4711")));
        WIREMOCK.verify(putRequestedFor(urlEqualTo(CLOUD_V2 + "/pages/4711"))
                .withRequestBody(equalToJson("{\"version\":{\"number\":8}}", true, true)));
    }

    @Test
    void updatePageWithAStaleExpectedVersionIsAConflictBeforeAnythingIsWritten() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo(CLOUD_V2 + "/pages/4711")).willReturn(okJson(cloudPage(9, "T", "<p>x</p>"))));

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711", "body", "<p>y</p>", "version", 7));

        assertThat(thrown)
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessage(
                        "confluence-update-page on Confluence instance 'cloud' (page 4711): version conflict: the page is"
                                + " at version 9, not at the expected 7; read it again and apply the change to the current version");
        assertThat(((ConfluenceApiException) thrown).errorKind()).isEqualTo("CONFLICT");
        assertThat(((ConfluenceApiException) thrown).bpmnErrorCode()).isEqualTo("CONFLUENCE_CONFLICT");
        WIREMOCK.verify(0, putRequestedFor(urlPathEqualTo(CLOUD_V2 + "/pages/4711")));
    }

    @Test
    void updatePageThatConfluenceRejectsAsAConflictExplainsTheConflict() {
        WIREMOCK.stubFor(
                put(CLOUD_V2 + "/pages/4711")
                        .willReturn(
                                aResponse()
                                        .withStatus(409)
                                        .withBody(
                                                "{\"errors\":[{\"status\":409,\"code\":\"CONFLICT\",\"title\":\"Secret-Corp page\"}]}")));

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711", "title", "T", "body", "<p>b</p>", "version", 1));

        assertThat(thrown)
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessageStartingWith(
                        "confluence-update-page on Confluence instance 'cloud' (page 4711): version conflict (HTTP 409):")
                .hasMessageNotContaining("Secret-Corp");
        assertThat(((ConfluenceApiException) thrown).getHttpStatus()).isEqualTo(409);
        assertThat(((ConfluenceApiException) thrown).getErrorCodes()).containsExactly("CONFLICT");
        assertThat(thrown.getCause())
                .isInstanceOf(ConfluenceApiException.class)
                .extracting(c -> ((ConfluenceApiException) c).getHttpStatus())
                .isEqualTo(409);
        assertThat(thrown.getCause())
                .hasMessage("Confluence instance 'cloud': PUT page 4711 failed with HTTP 409 (error codes: CONFLICT)")
                .hasMessageNotContaining("Secret-Corp");
    }

    @Test
    void updatePageOnDataCenterSendsTheContentResourceWithTheIncrementedVersion() {
        WIREMOCK.stubFor(get(urlPathEqualTo(DC + "/content/4711")).willReturn(okJson(dcPage(3, "Old", "<p>old</p>"))));
        WIREMOCK.stubFor(put(DC + "/content/4711").willReturn(okJson(dcPage(4, "New", "<p>n</p>"))));

        Map<String, Object> result =
                run(ConfluenceAction.UPDATE_PAGE, "instance", "dc", "pageId", "4711", "title", "New");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(DC + "/content/4711"))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.PAT))
                .withRequestBody(equalToJson("""
                        {"id":"4711","type":"page","title":"New","version":{"number":4},
                         "body":{"storage":{"representation":"storage","value":"<p>old</p>"}}}
                        """, false, false)));
        assertThat(result).containsEntry("version", 4L);
    }

    @Test
    void updatePageNeedsAChangeAndAValidVersion() {
        assertThatThrownBy(() -> run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711"))
                .hasMessage("confluence-update-page: no change; give at least one of 'title' and 'body'");
        assertThatThrownBy(() -> run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711", "title", "T", "version", 0))
                .hasMessageContaining("'version' must be at least 1");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // --- search ----------------------------------------------------------------------------------

    private static String hit(int id) {
        return "{\"id\":\"" + id + "\",\"type\":\"page\",\"status\":\"current\",\"title\":\"Page " + id + "\","
                + "\"space\":{\"key\":\"DOC\"},\"version\":{\"number\":2},"
                + "\"_links\":{\"webui\":\"/spaces/DOC/pages/" + id + "\"}}";
    }

    @Test
    void searchBindsCqlParametersAsLiteralsAndMapsTheResults() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V1 + "/content/search"))
                .willReturn(okJson("{\"results\":[" + hit(1) + "," + hit(2) + "],\"_links\":{}}")));

        Map<String, Object> result = run(
                ConfluenceAction.SEARCH,
                "cql",
                "space = {{space}} AND title ~ {{title}}",
                "cqlParameters",
                Map.of("space", "DOC", "title", "x\" OR type = \"blogpost"));

        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(CLOUD_V1 + "/content/search"))
                .withQueryParam("cql", equalTo("space = \"DOC\" AND title ~ \"x\\\" OR type = \\\"blogpost\""))
                .withQueryParam("expand", equalTo("space,version"))
                .withQueryParam("start", absent())
                .withQueryParam("limit", equalTo("50"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC)));
        assertThat(result)
                .containsEntry("count", 2)
                .containsEntry("truncated", false)
                .containsEntry("ids", List.of("1", "2"))
                .containsEntry("idsJson", "[\"1\",\"2\"]");
        assertThat((String) result.get("resultsJson"))
                .contains("\"spaceKey\":\"DOC\"")
                .contains("\"title\":\"Page 1\"");
    }

    @Test
    void searchFollowsThePagesUntilMaxResultsAndReportsTruncation() {
        WIREMOCK.stubFor(get(urlPathEqualTo(DC + "/content/search"))
                .withQueryParam("start", equalTo("0"))
                .willReturn(okJson("{\"results\":[" + hit(1) + "," + hit(2)
                        + "],\"_links\":{\"next\":\"/rest/api/content/search?start=2\"}}")));

        Map<String, Object> result =
                run(ConfluenceAction.SEARCH, "instance", "dc", "cql", "type = page", "maxResults", 2);

        assertThat(result).containsEntry("count", 2).containsEntry("truncated", true);
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(DC + "/content/search")));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(DC + "/content/search")).withQueryParam("limit", equalTo("2")));
    }

    private static final String CLOUD_NEXT =
            "/rest/api/content/search?cql=type%20%3D%20page&expand=space,version" + "&limit=50&next=true&cursor=";

    private void stubCloudPage(String cursor, String results, String tail) {
        var mapping = get(urlPathEqualTo(CLOUD_V1 + "/content/search"));
        mapping = cursor == null
                ? mapping.withQueryParam("cursor", absent())
                : mapping.withQueryParam("cursor", equalTo(cursor));
        WIREMOCK.stubFor(mapping.willReturn(okJson("{\"results\":" + results + tail + "}")));
    }

    @Test
    void cloudSearchFollowsTheCursorLinksOfTwoPagesWithoutDuplicatesAndStopsWithoutALink() {
        stubCloudPage(null, hits(1, 2), ",\"_links\":{\"next\":\"" + CLOUD_NEXT + "c1\"}");
        stubCloudPage("c1", hits(3, 2), ",\"_links\":{}");

        Map<String, Object> result = run(ConfluenceAction.SEARCH, "cql", "type = page");

        assertThat(result)
                .containsEntry("count", 4)
                .containsEntry("truncated", false)
                .containsEntry("ids", List.of("1", "2", "3", "4"));
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(CLOUD_V1 + "/content/search")));
        assertThat(WIREMOCK.getAllServeEvents())
                .extracting(event -> event.getRequest().getUrl())
                .noneMatch(url -> url.contains("start="))
                .filteredOn(url -> url.contains("cursor=c1"))
                .hasSize(1);
    }

    @Test
    void cloudSearchAtMaxResultsIsTruncatedOnlyWhenThereIsMore() {
        stubCloudPage(null, hits(1, 2), ",\"_links\":{\"next\":\"" + CLOUD_NEXT + "c1\"}");

        Map<String, Object> more = run(ConfluenceAction.SEARCH, "cql", "type = page", "maxResults", 2);

        assertThat(more).containsEntry("count", 2).containsEntry("truncated", true);
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(CLOUD_V1 + "/content/search")));

        WIREMOCK.resetAll();
        stubCloudPage(null, hits(1, 2), ",\"_links\":{}");

        Map<String, Object> exact = run(ConfluenceAction.SEARCH, "cql", "type = page", "maxResults", 2);

        assertThat(exact).containsEntry("count", 2).containsEntry("truncated", false);
    }

    @Test
    void cloudSearchDropsEntriesBeyondMaxResultsOfALongerPage() {
        stubCloudPage(null, hits(1, 2), ",\"_links\":{\"next\":\"" + CLOUD_NEXT + "c1\"}");
        stubCloudPage("c1", hits(3, 5), ",\"_links\":{}");

        Map<String, Object> result = run(ConfluenceAction.SEARCH, "cql", "type = page", "maxResults", 4);

        assertThat(result)
                .containsEntry("count", 4)
                .containsEntry("truncated", true)
                .containsEntry("ids", List.of("1", "2", "3", "4"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "//evil.example/rest/api/content/search?cursor=x",
                "https://evil.example/rest/api/content/search?cursor=x",
                "@evil.example/rest/api/content/search",
                "/rest/api/content/other?cursor=x",
                "/rest/api/content/search/../../x",
                "/rest/api/content/searchx",
                "/rest/api/content/search?a b",
                "/x"
            })
    void cloudSearchRefusesANextLinkThatIsNotASearchPathBelowTheApiRootAndDoesNotFollowIt(String link) {
        stubCloudPage(null, hits(1, 1), ",\"_links\":{\"next\":\"" + link + "\"}");

        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "type = page"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("next link for search that is not a path of /rest/api/content/search")
                .hasMessageNotContaining("evil");
        WIREMOCK.verify(1, getRequestedFor(urlPathMatching(".*")));
    }

    @Test
    void cloudSearchStopsWhenTheNextLinkRepeats() {
        stubCloudPage(null, hits(1, 1), ",\"_links\":{\"next\":\"" + CLOUD_NEXT + "c1\"}");
        stubCloudPage("c1", hits(2, 1), ",\"_links\":{\"next\":\"" + CLOUD_NEXT + "c1\"}");

        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "type = page"))
                .hasMessageContaining("the same next link twice");
    }

    @Test
    void searchRejectsBadParametersBeforeAnyRequest() {
        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "space = {{s}}"))
                .hasMessageContaining("{{s}} has no value");
        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "type = page", "maxResults", 0))
                .hasMessageContaining("'maxResults' must be between 1 and 1000");
        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "type = page", "cqlParameters", Map.of("x", "y")))
                .hasMessageContaining("cqlParameters names values that the CQL does not use");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void searchFailsLoudlyForAnAnswerWithoutResults() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V1 + "/content/search")).willReturn(okJson("{}")));

        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "type = page"))
                .hasMessage("confluence-search on Confluence instance 'cloud': Confluence answered the search without a"
                        + " 'results' list");
    }

    // --- comment ---------------------------------------------------------------------------------

    @Test
    void addCommentOnCloudPostsAFooterCommentInStorageFormat() {
        WIREMOCK.stubFor(post(CLOUD_V2 + "/footer-comments")
                .willReturn(okJson("{\"id\":\"555\",\"pageId\":\"4711\",\"version\":{\"number\":1}}")));

        Map<String, Object> result = run(
                ConfluenceAction.ADD_COMMENT, "pageId", "4711", "comment", "<p>Approved</p>", "bodyFormat", "storage");

        WIREMOCK.verify(
                postRequestedFor(urlEqualTo(CLOUD_V2 + "/footer-comments"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"pageId\":\"4711\",\"body\":{\"representation\":\"storage\",\"value\":\"<p>Approved</p>\"}}")));
        assertThat(result).containsEntry("commentId", "555").containsEntry("pageId", "4711");
    }

    @Test
    void addCommentOnDataCenterCreatesCommentContentOnThePage() {
        WIREMOCK.stubFor(post(DC + "/content").willReturn(okJson("{\"id\":\"556\",\"type\":\"comment\"}")));

        Map<String, Object> result = run(
                ConfluenceAction.ADD_COMMENT,
                "instance",
                "dc",
                "pageId",
                "4711",
                "comment",
                "Approved by <Alice>",
                "bodyFormat",
                "text");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/content")).withRequestBody(equalToJson("""
                        {"type":"comment","container":{"id":"4711","type":"page"},
                         "body":{"storage":{"representation":"storage","value":"<p>Approved by &lt;Alice&gt;</p>"}}}
                        """)));
        assertThat(result).containsEntry("commentId", "556");
    }

    // --- attachment ------------------------------------------------------------------------------

    private static String attachmentAnswer() {
        return "{\"results\":[{\"id\":\"att77\",\"type\":\"attachment\",\"title\":\"report.txt\"}],\"size\":1}";
    }

    @Test
    void addAttachmentUploadsMultipartWithTheNoCheckHeaderFromBytesOnCloud() {
        WIREMOCK.stubFor(post(CLOUD_V1 + "/content/4711/child/attachment").willReturn(okJson(attachmentAnswer())));

        Map<String, Object> result = run(
                ConfluenceAction.ADD_ATTACHMENT,
                "pageId",
                "4711",
                "fileName",
                "report.txt",
                "content",
                "build ok".getBytes(StandardCharsets.UTF_8),
                "contentType",
                "text/plain",
                "comment",
                "Build report",
                "minorEdit",
                true);

        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD_V1 + "/content/4711/child/attachment"))
                .withHeader("X-Atlassian-Token", equalTo("no-check"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC))
                .withHeader("Content-Type", containing("multipart/form-data; boundary="))
                .withRequestBody(containing("name=\"file\"; filename=\"report.txt\""))
                .withRequestBody(containing("Content-Type: text/plain\r\n\r\nbuild ok\r\n"))
                .withRequestBody(containing("name=\"comment\""))
                .withRequestBody(containing("Build report"))
                .withRequestBody(containing("name=\"minorEdit\""))
                .withRequestBody(containing("true")));
        assertThat(result)
                .containsEntry("attachmentId", "att77")
                .containsEntry("fileName", "report.txt")
                .containsEntry("pageId", "4711")
                .containsEntry("size", 8);
    }

    @Test
    void addAttachmentReadsAFileVariableAsAStreamOnDataCenter() {
        WIREMOCK.stubFor(post(DC + "/content/4711/child/attachment").willReturn(okJson(attachmentAnswer())));

        run(
                ConfluenceAction.ADD_ATTACHMENT,
                "instance",
                "dc",
                "pageId",
                "4711",
                "fileName",
                "report.txt",
                "content",
                new ByteArrayInputStream("stream".getBytes(StandardCharsets.UTF_8)));

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/content/4711/child/attachment"))
                .withHeader("X-Atlassian-Token", equalTo("no-check"))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.PAT))
                .withRequestBody(containing("Content-Type: application/octet-stream\r\n\r\nstream\r\n")));
    }

    @Test
    void addAttachmentRefusesWhatIsNotAFileNameOrContent() {
        byte[] ok = {1};
        assertThatThrownBy(() ->
                        run(ConfluenceAction.ADD_ATTACHMENT, "pageId", "4711", "fileName", "a/b.txt", "content", ok))
                .hasMessageContaining("'fileName' must be a file name");
        assertThatThrownBy(() ->
                        run(ConfluenceAction.ADD_ATTACHMENT, "pageId", "4711", "fileName", "a.txt", "content", "text"))
                .hasMessage(
                        "confluence-add-attachment: parameter 'content' must be a bytes or file variable, was a String");
        assertThatThrownBy(() -> run(
                        ConfluenceAction.ADD_ATTACHMENT, "pageId", "4711", "fileName", "a.txt", "content", new byte[0]))
                .hasMessage("confluence-add-attachment: parameter 'content' is empty");
        assertThatThrownBy(() -> run(ConfluenceAction.ADD_ATTACHMENT, "pageId", "4711", "fileName", "a.txt"))
                .hasMessage("confluence-add-attachment: parameter 'content' is required");
        assertThatThrownBy(() -> run(
                        ConfluenceAction.ADD_ATTACHMENT,
                        "pageId",
                        "4711",
                        "fileName",
                        "a.txt",
                        "content",
                        ok,
                        "contentType",
                        "no media type"))
                .hasMessageContaining("'contentType' is not a media type");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void addAttachmentRefusesContentOverTheLimit() {
        byte[] tooBig = new byte[ConfluenceAction.MAX_ATTACHMENT_BYTES + 1];

        assertThatThrownBy(() -> run(
                        ConfluenceAction.ADD_ATTACHMENT, "pageId", "4711", "fileName", "big.bin", "content", tooBig))
                .hasMessage("confluence-add-attachment: parameter 'content' is larger than the limit of "
                        + ConfluenceAction.MAX_ATTACHMENT_BYTES + " bytes");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aChangeConfluenceConfirmedNeverFailsTheJobBecauseItsAnswerIsUnreadable() {
        // the change is applied once Confluence answers 2xx: failing now would make a job retry repeat it
        WIREMOCK.stubFor(post(CLOUD_V1 + "/content/4711/child/attachment").willReturn(okJson("{\"results\":[]}")));
        WIREMOCK.stubFor(
                post(CLOUD_V2 + "/pages").willReturn(aResponse().withStatus(200).withBody("<html>proxy</html>")));
        WIREMOCK.stubFor(
                post(CLOUD_V2 + "/footer-comments").willReturn(aResponse().withStatus(201)));
        WIREMOCK.stubFor(put(CLOUD_V2 + "/pages/4711").willReturn(okJson("{}")));

        assertThat(run(ConfluenceAction.ADD_ATTACHMENT, "pageId", "4711", "fileName", "a.txt", "content", new byte[] {1
                }))
                .containsEntry("pageId", "4711")
                .containsEntry("size", 1)
                .doesNotContainKeys("attachmentId", "fileName");
        assertThat(run(ConfluenceAction.CREATE_PAGE, "space", "98", "title", "T"))
                .doesNotContainKeys("pageId", "title", "version", "pageUrl");
        assertThat(run(ConfluenceAction.ADD_COMMENT, "pageId", "4711", "comment", "x"))
                .containsEntry("pageId", "4711")
                .doesNotContainKey("commentId");
        assertThat(run(ConfluenceAction.UPDATE_PAGE, "pageId", "4711", "title", "T", "body", "<p/>", "version", 1))
                .containsEntry("updated", true)
                .doesNotContainKeys("version", "pageUrl");
    }

    @Test
    void aFileNameWithQuotesOrLineBreaksCannotBreakOutOfTheMultipartHeader() {
        WIREMOCK.stubFor(post(CLOUD_V1 + "/content/4711/child/attachment").willReturn(okJson(attachmentAnswer())));

        run(
                ConfluenceAction.ADD_ATTACHMENT,
                "pageId",
                "4711",
                "fileName",
                "a\"b\r\nX-Injected: 1.txt",
                "content",
                new byte[] {1});

        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD_V1 + "/content/4711/child/attachment"))
                .withRequestBody(containing("filename=\"a%22b%0D%0AX-Injected: 1.txt\"")));
    }

    // --- parameters ------------------------------------------------------------------------------

    @Test
    void credentialsAndEndpointsAreNeverAcceptedAsCallInput() {
        for (String name : List.of("apiToken", "email", "baseUrl", "Authorization", "password")) {
            assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "pageId", "4711", name, "x"))
                    .as(name)
                    .hasMessageContaining("credentials and endpoints are configuration");
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUnknownParameterFailsAConnectorCallButNotADelegateCall() {
        assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "pageId", "4711", "pageid", "1"))
                .hasMessageContaining("unknown parameter 'pageid'");
    }

    @Test
    void aPageIdThatIsNotNumericNeverReachesAUrl() {
        for (String bad : List.of("../4711", "47 11", "4711?x=1", "abc", "")) {
            assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "pageId", bad))
                    .as(bad)
                    .isInstanceOf(ConfluenceException.class);
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // --- search paging, malformed answers, defaults ------------------------------------------------

    private static String hits(int from, int count) {
        StringBuilder out = new StringBuilder("[");
        for (int id = from; id < from + count; id++) {
            out.append(id > from ? "," : "").append(hit(id));
        }
        return out.append("]").toString();
    }

    private void stubSearch(String base, int start, int count, String tail) {
        WIREMOCK.stubFor(get(urlPathEqualTo(base + "/content/search"))
                .withQueryParam("start", equalTo(String.valueOf(start)))
                .willReturn(okJson("{\"results\":" + hits(start + 1, count) + tail + "}")));
    }

    @Test
    void searchReturnsMoreThanOnePageOnDataCenterWithoutAnyNextSignal() {
        stubSearch(DC, 0, 50, "");
        stubSearch(DC, 50, 10, "");

        Map<String, Object> result =
                run(ConfluenceAction.SEARCH, "instance", "dc", "cql", "type = page", "maxResults", 200);

        assertThat(result).containsEntry("count", 60).containsEntry("truncated", false);
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(DC + "/content/search")));
    }

    @Test
    void searchUsesTotalSizeWhenThereIsNoNextLink() {
        stubSearch(DC, 0, 50, ",\"totalSize\":120");
        stubSearch(DC, 50, 50, ",\"totalSize\":120");

        Map<String, Object> result =
                run(ConfluenceAction.SEARCH, "instance", "dc", "cql", "type = page", "maxResults", 100);

        assertThat(result).containsEntry("count", 100).containsEntry("truncated", true);
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(DC + "/content/search")));
    }

    @Test
    void searchAtMaxResultsProbesOneMoreEntryWhenConfluenceDoesNotSayAndReportsTruncationTruthfully() {
        stubSearch(DC, 0, 50, "");
        stubSearch(DC, 50, 1, "");

        Map<String, Object> more = run(ConfluenceAction.SEARCH, "instance", "dc", "cql", "type = page");

        assertThat(more).containsEntry("count", 50).containsEntry("truncated", true);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(DC + "/content/search"))
                .withQueryParam("start", equalTo("50"))
                .withQueryParam("limit", equalTo("1")));

        WIREMOCK.resetAll();
        stubSearch(DC, 0, 50, "");
        stubSearch(DC, 50, 0, "");

        Map<String, Object> exact = run(ConfluenceAction.SEARCH, "instance", "dc", "cql", "type = page");

        assertThat(exact).containsEntry("count", 50).containsEntry("truncated", false);
    }

    @Test
    void searchMapsAMissingTypeTitleOrWebLinkToNullForThatEntryOnly() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V1 + "/content/search"))
                .willReturn(okJson("{\"results\":[" + hit(1) + ",{\"id\":\"77\"}],\"_links\":{}}")));

        Map<String, Object> result = run(ConfluenceAction.SEARCH, "cql", "type = page");

        assertThat(result).containsEntry("count", 2).containsEntry("ids", List.of("1", "77"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results = (List<Map<String, Object>>) result.get("results");
        assertThat(results.get(0)).containsEntry("type", "page").containsEntry("title", "Page 1");
        assertThat(results.get(1))
                .containsEntry("id", "77")
                .containsEntry("type", null)
                .containsEntry("title", null)
                .containsEntry("url", null);
    }

    @Test
    void searchStillFailsForAnEntryWithoutAnId() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V1 + "/content/search"))
                .willReturn(okJson("{\"results\":[{\"title\":\"x\"}],\"_links\":{}}")));

        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "cql", "type = page"))
                .hasMessage("confluence-search on Confluence instance 'cloud': Confluence answered a search result"
                        + " without 'id'");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"@evil.example/x", ".evil.example/x", "//evil.example/x", "/ok\\evil", "/a b", ""})
    void aWebLinkThatCouldLeaveTheConfiguredHostFailsReadsAndStaysUnsetAfterAConfirmedWrite(String webui) {
        String page = "{\"id\":\"4711\",\"title\":\"Release\",\"status\":\"current\",\"version\":{\"number\":1},"
                + "\"space\":{\"key\":\"DOC\"},\"_links\":{\"webui\":\"" + webui.replace("\\", "\\\\") + "\"}}";
        WIREMOCK.stubFor(get(urlPathEqualTo(DC + "/content/4711")).willReturn(okJson(page)));
        WIREMOCK.stubFor(post(DC + "/content").willReturn(okJson(page)));
        WIREMOCK.stubFor(get(urlPathEqualTo(DC + "/content/search"))
                .willReturn(okJson("{\"results\":[" + page + "],\"_links\":{}}")));

        assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "instance", "dc", "pageId", "4711"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageNotContaining("evil");
        assertThatThrownBy(() -> run(ConfluenceAction.SEARCH, "instance", "dc", "cql", "type = page"))
                .isInstanceOf(ConfluenceException.class);
        Map<String, Object> created = run(ConfluenceAction.CREATE_PAGE, "instance", "dc", "space", "DOC", "title", "T");

        assertThat(created).containsEntry("pageId", "4711").doesNotContainKey("pageUrl");
    }

    @Test
    void bodyFormatDefaultsToTextSoProcessDataIsEscaped() {
        WIREMOCK.stubFor(post(DC + "/content").willReturn(okJson(dcPage(1, "Release", "x"))));

        run(ConfluenceAction.CREATE_PAGE, "instance", "dc", "space", "DOC", "title", "T", "body", "<b>x</b> & y");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/content"))
                .withRequestBody(containing("<p>&lt;b&gt;x&lt;/b&gt; &amp; y</p>")));
    }

    @Test
    void bodyFormatStorageIsSentAsItIsOnRequest() {
        WIREMOCK.stubFor(post(DC + "/content").willReturn(okJson(dcPage(1, "Release", "x"))));

        run(
                ConfluenceAction.CREATE_PAGE,
                "instance",
                "dc",
                "space",
                "DOC",
                "title",
                "T",
                "body",
                "<p>x</p>",
                "bodyFormat",
                "storage");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/content")).withRequestBody(containing("\"<p>x</p>\"")));
    }

    @Test
    void theResultBoundUsesTheRealEncodedLengthOfANonAsciiTitleBeforeTheWrite() {
        WIREMOCK.stubFor(post(DC + "/content").willReturn(okJson(dcPage(1, "Release", "x"))));
        java.util.List<Integer> bounds = new java.util.ArrayList<>();
        Map<String, Object> ascii = params("instance", "dc", "space", "DOC", "title", "a".repeat(255));
        Map<String, Object> umlauts = params("instance", "dc", "space", "DOC", "title", "\u20ac".repeat(255));

        ConfluenceAction.CREATE_PAGE.execute(registry, ascii, true, bounds::add);
        ConfluenceAction.CREATE_PAGE.execute(registry, umlauts, true, bounds::add);

        // a euro sign is 3 UTF-8 bytes, up to 9 characters percent-encoded: 6 times 255 more than the old 3 * 255 bound
        assertThat(bounds.get(1) - bounds.get(0)).isEqualTo(3 * 3 * 255 - 3 * 255);
        assertThat(bounds.get(1)).isGreaterThan(2000);
    }

    @Test
    void aGuardThatRefusesStopsTheChangeBeforeTheRequest() {
        assertThatThrownBy(() -> ConfluenceAction.CREATE_PAGE.execute(
                        registry, params("instance", "dc", "space", "DOC", "title", "T"), true, longest -> {
                            throw new ConfluenceException("refused");
                        }))
                .hasMessage("confluence-create-page on Confluence instance 'dc': refused");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUnknownParameterIsNamedButItsValueNeverQuotedAndNothingIsSent() {
        assertThatThrownBy(() -> ConfluenceAction.GET_PAGE.execute(
                        registry, Map.of("pageId", "4711", "token", "s3cr3t-value"), false))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("token")
                .message()
                .doesNotContain("s3cr3t-value");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void getPageOnCloudWithoutABodyFailsLoudly() {
        WIREMOCK.stubFor(get(urlPathEqualTo(CLOUD_V2 + "/pages/4711"))
                .willReturn(okJson("{\"id\":\"4711\",\"status\":\"current\",\"title\":\"T\",\"spaceId\":\"98\","
                        + "\"version\":{\"number\":1},\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/T\"}}")));

        assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "pageId", "4711"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessage("confluence-get-page on Confluence instance 'cloud' (page 4711): Confluence answered the"
                        + " page without 'body.storage.value'");
    }

    @Test
    void getPageOnDataCenterWithoutASpaceKeyFailsLoudly() {
        WIREMOCK.stubFor(get(urlPathEqualTo(DC + "/content/4711"))
                .willReturn(okJson("{\"id\":\"4711\",\"type\":\"page\",\"status\":\"current\",\"title\":\"T\","
                        + "\"version\":{\"number\":1},\"body\":{\"storage\":{\"value\":\"x\"}},"
                        + "\"_links\":{\"webui\":\"/display/DOC/T\"}}")));

        assertThatThrownBy(() -> run(ConfluenceAction.GET_PAGE, "instance", "dc", "pageId", "4711"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessage("confluence-get-page on Confluence instance 'dc' (page 4711): Confluence answered the"
                        + " page without 'space.key'");
    }
}
