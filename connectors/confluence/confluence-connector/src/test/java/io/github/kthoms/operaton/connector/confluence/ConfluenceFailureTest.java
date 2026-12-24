/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/** What reaches the process when Confluence says no: explicit exceptions, opt-in BPMN errors, bounded retries, no leaks. */
class ConfluenceFailureTest extends WireMockSupport {

    private static final String PAGE = "/wiki/api/v2/pages/4711";
    private static final String PAGE_QUERY = PAGE + "?body-format=storage";

    private final ConfluenceInstanceRegistry registry = new ConfluenceInstanceRegistry(TestInstances.all(), "cloud");

    private Map<String, Object> getPage(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>(ConfluenceActionTest.params(keysAndValues));
        parameters.putIfAbsent("pageId", "4711");
        return ConfluenceAction.GET_PAGE.execute(registry, parameters, true);
    }

    @Test
    void aRejectedCreateNamesTheErrorCodesButNeverQuotesConfluenceOrThePageData() {
        WIREMOCK.stubFor(post("/wiki/api/v2/pages")
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"errors\":[{\"status\":400,\"code\":\"INVALID_REQUEST_PARAMETER\","
                                + "\"title\":\"Title 'Payment for Secret-Corp' is invalid\",\"detail\":null},"
                                + "{\"code\":\"not a code!\"},{\"code\":\"INVALID_REQUEST_PARAMETER\"}]}")));

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> ConfluenceAction.CREATE_PAGE.execute(
                registry,
                ConfluenceActionTest.params("space", "123", "title", "Payment for Secret-Corp", "body", "<p>x</p>"),
                true));

        assertThat(thrown)
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessage("Confluence instance 'cloud': POST page failed with HTTP 400"
                        + " (error codes: INVALID_REQUEST_PARAMETER)");
        ConfluenceApiException api = (ConfluenceApiException) thrown;
        assertThat(api.getHttpStatus()).isEqualTo(400);
        assertThat(api.getErrorCodes()).containsExactly("INVALID_REQUEST_PARAMETER");
        assertThat(api.errorKind()).isEqualTo("BAD_REQUEST");
        assertThat(api.bpmnErrorCode()).isEqualTo("CONFLUENCE_BAD_REQUEST");
        assertThat(thrown.getMessage())
                .doesNotContain("Secret-Corp")
                .doesNotContain(TestInstances.API_TOKEN)
                .doesNotContain(TestInstances.EMAIL);
    }

    @Test
    void aMissingPageIsAnExceptionByDefaultAndABpmnErrorWhenSelected() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"errors\":[{\"status\":404,\"code\":\"NOT_FOUND\"}]}")));

        assertThatThrownBy(() -> getPage())
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessage("Confluence instance 'cloud': GET page 4711 failed with HTTP 404 (error codes: NOT_FOUND)")
                .satisfies(e ->
                        assertThat(((ConfluenceApiException) e).errorKind()).isEqualTo("NOT_FOUND"));

        Throwable error =
                org.assertj.core.api.Assertions.catchThrowable(() -> getPage("bpmnErrorOn", "not-found, conflict"));

        assertThat(error).isInstanceOf(BpmnError.class);
        assertThat(((BpmnError) error).getErrorCode()).isEqualTo("CONFLUENCE_NOT_FOUND");
        assertThat(error.getCause()).isInstanceOf(ConfluenceApiException.class);
    }

    @Test
    void aFailureThatWasNotSelectedStaysAnException() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY)).willReturn(aResponse().withStatus(403)));

        assertThatThrownBy(() -> getPage("bpmnErrorOn", List.of("NOT_FOUND")))
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessageContaining("HTTP 403");
    }

    @Test
    void authenticationAndServerErrorsCanNeverBecomeBpmnErrors() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .inScenario("flaky")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(401))
                .willSetStateTo("down"));
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .inScenario("flaky")
                .whenScenarioStateIs("down")
                .willReturn(aResponse().withStatus(503).withBody("<html>Service Unavailable</html>")));

        String all = "BAD_REQUEST,FORBIDDEN,NOT_FOUND,CONFLICT";
        assertThatThrownBy(() -> getPage("bpmnErrorOn", all))
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessageContaining("HTTP 401")
                .satisfies(e ->
                        assertThat(((ConfluenceApiException) e).bpmnErrorCode()).isNull());
        assertThatThrownBy(() -> getPage("bpmnErrorOn", all))
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessage("Confluence instance 'cloud': GET page 4711 failed with HTTP 503")
                .satisfies(e ->
                        assertThat(((ConfluenceApiException) e).getErrorCodes()).isEmpty());
    }

    @Test
    void anUnknownBpmnErrorKindFailsBeforeAnyRequest() {
        assertThatThrownBy(() -> getPage("bpmnErrorOn", "TEAPOT"))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("unknown value; allowed: [BAD_REQUEST, CONFLICT, FORBIDDEN, NOT_FOUND]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aRateLimitedCallIsRetriedAfterTheWaitConfluenceAskedFor() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .inScenario("limit")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(
                get(urlEqualTo(PAGE_QUERY))
                        .inScenario("limit")
                        .whenScenarioStateIs("ok")
                        .willReturn(
                                okJson(
                                        "{\"id\":\"4711\",\"status\":\"current\",\"title\":\"S\",\"spaceId\":\"9\",\"version\":{\"number\":3},\"body\":{\"storage\":{\"value\":\"<p>x</p>\"}},\"_links\":{\"webui\":\"/spaces/DOC/pages/4711/S\"}}")));

        assertThat(getPage()).containsEntry("title", "S");

        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(PAGE_QUERY)));
    }

    @Test
    void aCallThatStaysRateLimitedFailsAfterTheRetriesWithTheWaitInTheException() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0")));

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> ConfluenceAction.GET_PAGE.execute(
                registry, ConfluenceActionTest.params("pageId", "4711", "instance", "limited"), true));

        assertThat(thrown)
                .isInstanceOf(ConfluenceRateLimitedException.class)
                .hasMessage(
                        "Confluence instance 'limited': GET page 4711 is still rate limited (HTTP 429) after 1 retry");
        assertThat(((ConfluenceRateLimitedException) thrown).getRetryAfter()).isEqualTo(Duration.ZERO);
        assertThat(((ConfluenceRateLimitedException) thrown).getHttpStatus()).isEqualTo(429);
        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(PAGE_QUERY)));
    }

    @Test
    void aWaitLongerThanMaxRetryWaitFailsAtOnceWithoutSleeping() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "600")));

        assertThatThrownBy(() -> ConfluenceAction.GET_PAGE.execute(
                        registry, ConfluenceActionTest.params("pageId", "4711", "instance", "limited"), true))
                .isInstanceOf(ConfluenceRateLimitedException.class)
                .hasMessageContaining("asks to wait PT10M, more than max-retry-wait PT2S");
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo(PAGE_QUERY)));
    }

    @Test
    void nonStandardRetryAfterValuesNeverMakeTheClientSleepNegativeOrForever() {
        for (String value : new String[] {"-5", "soon", "NaN"}) {
            WIREMOCK.resetAll();
            WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                    .willReturn(aResponse().withStatus(429).withHeader("Retry-After", value)));

            assertThatThrownBy(() -> ConfluenceAction.GET_PAGE.execute(
                            registry, ConfluenceActionTest.params("pageId", "4711", "instance", "limited"), true))
                    .as(value)
                    .isInstanceOf(ConfluenceRateLimitedException.class);
        }
    }

    @Test
    void aRedirectIsNotFollowedSoCredentialsNeverLeaveTheConfiguredHost() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .willReturn(aResponse().withStatus(302).withHeader("Location", TestInstances.base() + "/elsewhere")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/elsewhere")).willReturn(okJson("{}")));

        assertThatThrownBy(() -> getPage())
                .isInstanceOf(ConfluenceApiException.class)
                .hasMessageContaining("HTTP 302");

        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/elsewhere")));
    }

    @Test
    void anAnswerWithoutTheBodyTheOperationNeedsFailsLoudly() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY)).willReturn(aResponse().withStatus(200)));
        assertThatThrownBy(() -> getPage())
                .isInstanceOf(ConfluenceException.class)
                .hasMessage("Confluence instance 'cloud': the answer for page 4711 (HTTP 200) has no body,"
                        + " but a JSON object was expected");

        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .willReturn(aResponse().withStatus(200).withBody("<html>login</html>")));
        assertThatThrownBy(() -> getPage())
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("is not a JSON object");

        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY)).willReturn(okJson("{\"id\":\"4711\"}")));
        assertThatThrownBy(() -> getPage())
                .hasMessage("confluence-get-page on Confluence instance 'cloud' (page 4711): Confluence answered the"
                        + " page without 'title'");
    }

    @Test
    void anUnreachableConfluenceIsATransportExceptionWithoutTheUrl() {
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setBaseUrl("http://localhost:1");
        config.setConnectTimeout(Duration.ofSeconds(1));
        ConfluenceInstanceRegistry unreachable = new ConfluenceInstanceRegistry(Map.of("down", config), null);

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                ConfluenceAction.GET_PAGE.execute(unreachable, ConfluenceActionTest.params("pageId", "4711"), true));

        assertThat(thrown)
                .isInstanceOf(ConfluenceException.class)
                .isNotInstanceOf(ConfluenceApiException.class)
                .hasMessageStartingWith("Cannot call Confluence instance 'down': GET page 4711: ")
                .hasMessageNotContaining("localhost");
        assertThat(thrown.getCause()).isNotNull();
    }

    @Test
    void aClosedRegistryRefusesFurtherCalls() {
        ConfluenceInstanceRegistry closed = new ConfluenceInstanceRegistry(TestInstances.all(), "cloud");
        closed.close();

        assertThatThrownBy(() -> closed.instance(null)).hasMessage("The Confluence instance registry is closed");
    }

    @Test
    void anAnswerLargerThanTheLimitIsRefusedNotTruncated() {
        WIREMOCK.stubFor(
                get(urlEqualTo(PAGE_QUERY)).willReturn(okJson("{\"pad\":\"" + "x".repeat(9 * 1024 * 1024) + "\"}")));

        assertThatThrownBy(() -> getPage())
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("answered with more than 8388608 bytes");
    }

    @Test
    void aPageAnswerWithoutAVersionNamesTheOperationAndTheInstance() {
        WIREMOCK.stubFor(get(urlEqualTo(PAGE_QUERY))
                .willReturn(okJson("{\"id\":\"4711\",\"status\":\"current\",\"title\":\"S\"}")));

        assertThatThrownBy(() -> getPage())
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("confluence-get-page")
                .hasMessageContaining("'cloud'")
                .hasMessageContaining("page 4711");
    }

    @Test
    void anUnusedCqlParameterNamesTheOperation() {
        assertThatThrownBy(() -> ConfluenceAction.SEARCH.execute(
                        registry,
                        ConfluenceActionTest.params("cql", "type = page", "cqlParameters", Map.of("unused", "x")),
                        true))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("confluence-search")
                .hasMessageContaining("'cloud'")
                .hasMessageContaining("unused");
    }
}
