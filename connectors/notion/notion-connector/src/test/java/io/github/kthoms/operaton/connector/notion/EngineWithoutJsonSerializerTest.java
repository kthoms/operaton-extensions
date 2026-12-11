/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static io.github.kthoms.operaton.connector.notion.Fixture.DATABASE;
import static io.github.kthoms.operaton.connector.notion.Fixture.PAGE;
import static io.github.kthoms.operaton.connector.notion.Fixture.json;
import static io.github.kthoms.operaton.connector.notion.Fixture.page;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": a write returns ids and a
 * URL that the delegate stores after Notion applied the change. A text longer than the string-variable-limit
 * needs the Spin JSON serializer; on an engine without it, a failure after the write would make every job
 * retry create another page or append the blocks again. A write whose result can exceed the limit is
 * therefore refused before any request; a write that fits, and every read, still works.
 */
class EngineWithoutJsonSerializerTest {

    static final WireMockServer WIREMOCK =
            new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        WIREMOCK.start();
        NotionPlugin plugin = new NotionPlugin();
        plugin.setDefaultWorkspace("team");
        NotionWorkspaceConfig tiny = Fixture.workspace("http://localhost:" + WIREMOCK.port());
        tiny.setStringVariableLimit(10);
        plugin.setWorkspaces(Map.of("team", Fixture.workspace("http://localhost:" + WIREMOCK.port()), "tiny", tiny));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("notion-no-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:notion-no-spin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/notion-no-spin.bpmn")
                .deploy();
    }

    @AfterAll
    static void stop() {
        engine.close();
        WIREMOCK.stop();
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(urlPathMatching("/v1/pages")).willReturn(json(200, page(PAGE, "Order", "Open", 1))));
        WIREMOCK.stubFor(patch(urlPathMatching("/v1/pages/.*")).willReturn(json(200, page(PAGE, "Order", "Open", 1))));
        WIREMOCK.stubFor(get(urlPathMatching("/v1/pages/.*")).willReturn(json(200, page(PAGE, "Order", "Open", 1))));
        WIREMOCK.stubFor(post(urlPathMatching("/v1/databases/.*/query"))
                .willReturn(json(200, Fixture.list(false, null, page(PAGE, "Order", "Open", 1)))));
        WIREMOCK.stubFor(
                patch(urlPathMatching("/v1/blocks/.*/children")).willReturn(json(200, Fixture.blocks(Fixture.BLOCK))));
    }

    private static Map<String, Object> variables(String operation, String workspace) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("op", operation);
        variables.put("ws", workspace);
        variables.put("databaseId", DATABASE);
        variables.put("pageId", PAGE);
        variables.put("properties", Map.of("Name", "Order"));
        variables.put("propertyTypes", Map.of("Name", "title"));
        variables.put("text", "hello");
        return variables;
    }

    private static void run(NotionClient.Operation operation, String workspace) {
        String id = switch (operation) {
            case CREATE_PAGE -> "createPage";
            case UPDATE_PAGE -> "updatePage";
            case GET_PAGE -> "getPage";
            case QUERY_DATABASE -> "queryDatabase";
            case APPEND_BLOCKS -> "appendBlocks";
        };
        engine.getRuntimeService().startProcessInstanceByKey("notion-no-spin", variables(id, workspace));
    }

    /**
     * The class table over every operation, so a new operation cannot be forgotten: with a limit below the
     * result length a writing operation is refused before any request; with the default limit all run.
     */
    @ParameterizedTest
    @EnumSource(NotionClient.Operation.class)
    void writesThatMayNotFitAreRefusedBeforeTheCallOnAnEngineWithoutSpin(NotionClient.Operation operation) {
        boolean writes = writes(operation);
        if (writes) {
            assertThatThrownBy(() -> run(operation, "tiny"))
                    .hasStackTraceContaining("Refused the Notion operation")
                    .hasStackTraceContaining("before the call")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        }
        run(operation, "team");
        assertThat(WIREMOCK.getAllServeEvents()).isNotEmpty();
    }

    private static boolean writes(NotionClient.Operation operation) {
        return switch (operation) {
            case CREATE_PAGE, UPDATE_PAGE, APPEND_BLOCKS -> true;
            case GET_PAGE, QUERY_DATABASE -> false;
        };
    }

    @Test
    void theRefusedWriteLeavesNoProcessInstance() {
        long before = engine.getRuntimeService().createProcessInstanceQuery().count();

        assertThatThrownBy(() -> run(NotionClient.Operation.CREATE_PAGE, "tiny"))
                .hasStackTraceContaining("Refused the Notion operation");

        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(before);
    }

    @Test
    void aReadThatFitsWorksWithoutSpinAndALongOneFailsAfterTheReadOnly() {
        run(NotionClient.Operation.GET_PAGE, "team");
        // a read may fail while storing: nothing changed in Notion, a retry is harmless
        assertThatThrownBy(() -> run(NotionClient.Operation.GET_PAGE, "tiny"))
                .hasStackTraceContaining("engine has no serializer for the data format application/json");
    }
}
