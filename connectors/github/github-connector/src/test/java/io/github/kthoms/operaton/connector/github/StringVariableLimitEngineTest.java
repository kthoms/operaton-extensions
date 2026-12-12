/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) against the WireMock stand-in for the GitHub API: the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The delegate's
 * text results up to the limit are string variables, one character more is a JSON object value; a limit outside 1 to
 * 4000 stops the engine at startup; an operation that creates something on GitHub is refused before the call when its
 * result might not fit and the engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest {

    private static final String REPO = "/repos/acme/platform";

    static final ProcessEngine DEFAULT_LIMIT = engine("github-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("github-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("github-limit-nospin", 100, false);
    static final ProcessEngine DEFAULT_NO_SPIN = engine("github-limit-default-nospin", null, false);

    private static GithubConnectorPlugin plugin(Integer limit) {
        GithubConnectorPlugin plugin = new GithubConnectorPlugin();
        plugin.setAccounts(Map.of("acme", GithubStub.token()));
        plugin.setDefaultAccount("acme");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, GithubConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        return configuration.buildProcessEngine();
    }

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        ProcessEngine engine = build(name, plugin(limit), spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/github-limit-pr-get.bpmn")
                .addClasspathResource("bpmn/github-limit-comment.bpmn")
                .addClasspathResource("bpmn/github-limit-release.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
        DEFAULT_NO_SPIN.close();
    }

    @BeforeEach
    void reset() {
        GithubStub.reset();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        String title = "t".repeat(length);
        GithubStub.SERVER.stubFor(get(urlEqualTo(REPO + "/pulls/77"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":7,\"number\":77,\"state\":\"open\",\"draft\":true,"
                                + "\"html_url\":\"https://github.com/acme/platform/pull/77\",\"merged\":false,"
                                + "\"mergeable\":true,\"mergeable_state\":\"clean\",\"title\":\"" + title + "\","
                                + "\"head\":{\"ref\":\"release\",\"sha\":\"abc123\"},\"base\":{\"ref\":\"main\"}}")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("github-limit-pr-get");

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "githubTitle");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(title);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("githubTitle")
                        .singleResult()
                        .getValue())
                .isEqualTo(title);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        GithubConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("github-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        GithubConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("github-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void anOperationThatCreatesIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues/42/comments"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":5,\"html_url\":\"https://github.com/acme/platform/issues/42#c5\"}")));

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("github-limit-comment", Map.of("bodyText", "hi")))
                .hasStackTraceContaining("Refused the GitHub operation 'github-issue-comment' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 100")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        GithubStub.SERVER.verify(0, postRequestedFor(urlEqualTo(REPO + "/issues/42/comments")));
    }

    @Test
    void anOperationThatCreatesRunsWhenTheEngineCanStoreAJsonObjectValue() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues/42/comments"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":5,\"html_url\":\"https://github.com/acme/platform/issues/42#c5\"}")));
        ProcessEngine spin = build("github-limit-write-spin", plugin(1), true);
        try {
            spin.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/github-limit-comment.bpmn")
                    .deploy();

            ProcessInstance instance = spin.getRuntimeService()
                    .startProcessInstanceByKey("github-limit-comment", Map.of("bodyText", "hi"));

            TypedValue stored = spin.getRuntimeService().getVariableTyped(instance.getId(), "githubHtmlUrl");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo("https://github.com/acme/platform/issues/42#c5");
        } finally {
            spin.close();
        }
    }

    @Test
    void aCommentOfAnySizeRunsWithoutSpinAtTheDefaultLimitBecauseTheResultIsShort() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/issues/42/comments"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":5,\"html_url\":\"https://github.com/acme/platform/issues/42#c5\"}")));

        ProcessInstance instance = DEFAULT_NO_SPIN
                .getRuntimeService()
                .startProcessInstanceByKey("github-limit-comment", Map.of("bodyText", "c".repeat(3000)));

        TypedValue stored = DEFAULT_NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "githubHtmlUrl");
        assertThat(stored).isInstanceOf(StringValue.class);
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(REPO + "/issues/42/comments")));
    }

    @Test
    void aReleaseNameThatIsEchoedCountsTowardsTheBoundAndTheRefusalNamesTheRemedy() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(REPO + "/releases"))
                .willReturn(aResponse().withStatus(201).withBody("{}")));

        // 512 for the URL, the tag and the SHA plus the 1600 characters of the name that come back as they are
        assertThatThrownBy(() -> DEFAULT_NO_SPIN
                        .getRuntimeService()
                        .startProcessInstanceByKey("github-limit-release", Map.of("releaseName", "n".repeat(1600))))
                .hasStackTraceContaining("Refused the GitHub operation 'github-release-create' before the call")
                .hasStackTraceContaining("raise the string-variable-limit to at least 2112 (at most 4000)");
        GithubStub.SERVER.verify(0, postRequestedFor(urlEqualTo(REPO + "/releases")));
    }

    @Test
    void aReadIsNeverRefusedAndIssuesOnlyGetRequests() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(REPO + "/pulls/77"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"id\":7,\"number\":77,\"state\":\"open\",\"draft\":true,"
                                                        + "\"html_url\":\"https://github.com/acme/platform/pull/77\",\"merged\":false,"
                                                        + "\"mergeable\":true,\"mergeable_state\":\"clean\",\"title\":\""
                                                        + "t".repeat(150)
                                                        + "\",\"head\":{\"ref\":\"release\",\"sha\":\"abc123\"},\"base\":{\"ref\":\"main\"}}")));

        // below the floor of every write and without Spin: the read runs, only its storing fails, loudly
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService().startProcessInstanceByKey("github-limit-pr-get"))
                .hasStackTraceContaining("Cannot store a text of 150 characters")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the GitHub operation"));
        GithubStub.SERVER.verify(1, getRequestedFor(urlEqualTo(REPO + "/pulls/77")));
        GithubStub.SERVER.verify(0, postRequestedFor(anyUrl()));
        GithubStub.SERVER.verify(0, putRequestedFor(anyUrl()));
        GithubStub.SERVER.verify(0, patchRequestedFor(anyUrl()));
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
