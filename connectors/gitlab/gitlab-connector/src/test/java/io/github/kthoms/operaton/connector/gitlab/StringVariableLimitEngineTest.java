/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against the WireMock stand-in for the GitLab API: the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A delegate's
 * text result up to the limit is a string variable, one character more is a JSON object value; a limit outside 1 to
 * 4000 stops the engine at startup; an operation that creates something on GitLab is refused before the call when its
 * result might not fit and the engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest {

    private static final String PIPELINE = GitlabStub.PROJECT + "/pipelines/9";

    static final ProcessEngine DEFAULT_LIMIT = engine("gitlab-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("gitlab-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("gitlab-limit-nospin", 100, false);
    static final ProcessEngine DEFAULT_NO_SPIN = engine("gitlab-limit-default-nospin", null, false);

    private static GitlabConnectorPlugin plugin(Integer limit) {
        GitlabConnectorPlugin plugin = new GitlabConnectorPlugin();
        plugin.setAccounts(Map.of("acme", GitlabStub.token()));
        plugin.setDefaultAccount("acme");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, GitlabConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/gitlab-limit-get.bpmn")
                .addClasspathResource("bpmn/gitlab-limit-create.bpmn")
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
        GitlabStub.reset();
    }

    private static void stubPipeline(String ref) {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(PIPELINE))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":9,\"status\":\"success\",\"ref\":\"" + ref + "\",\"sha\":\"abc123\","
                                + "\"web_url\":\"https://gitlab.example.com/x\"}")));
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
        stubPipeline("r".repeat(length));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("gitlab-limit-get");

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "gitlabRef");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
        }
        // either way the value reads back as the same String
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "gitlabRef"))
                .isEqualTo("r".repeat(length));
    }

    @Test
    void longTextWithoutAJsonSerializerFailsWithAnExplanationNotADatabaseError() {
        stubPipeline("r".repeat(101));
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService().startProcessInstanceByKey("gitlab-limit-get"))
                .hasMessageContaining("string-variable-limit")
                .hasMessageContaining("no serializer for the data format application/json");
    }

    @Test
    void aCreatingOperationIsRefusedBeforeTheCallWhenItsResultMightNotFitAndNothingCanStoreItAsJson() {
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService().startProcessInstanceByKey("gitlab-limit-create"))
                .hasMessageContaining("gitlab-issue-create")
                .hasMessageContaining("string-variable-limit is only 100");
        assertThat(GitlabStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void theDefaultLimitNeedsNoJsonSerializerForTheShortResultsOfACreation() {
        GitlabStub.SERVER.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(GitlabStub.PROJECT + "/issues"))
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withBody(
                                                "{\"id\":1,\"iid\":2,\"state\":\"opened\",\"web_url\":\"https://gitlab.example.com/a\"}")));
        ProcessInstance instance = DEFAULT_NO_SPIN.getRuntimeService().startProcessInstanceByKey("gitlab-limit-create");
        assertThat(instance.isEnded()).isFalse();
        assertThat(DEFAULT_NO_SPIN.getRuntimeService().getVariable(instance.getId(), "gitlabIid"))
                .isEqualTo(2L);
    }

    @Test
    void aLimitOutsideOneToFourThousandStopsTheEngineAtStartup() {
        for (int limit : new int[] {0, -5, 4001}) {
            assertThatThrownBy(() -> build("gitlab-limit-bad-" + limit, plugin(limit), true))
                    .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        }
    }
}
