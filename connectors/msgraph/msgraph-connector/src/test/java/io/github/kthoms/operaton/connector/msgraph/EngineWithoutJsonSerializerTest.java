/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": a delegate converts its
 * results after Microsoft Graph applied the write (mail sent, file uploaded, message posted, task created),
 * and on an engine without a JSON serializer (no Spin JSON) a text over the string-variable-limit cannot be
 * stored; the failure would make every job retry repeat the write. A write whose result may exceed the limit is
 * therefore refused before any request reaches Graph (not even the token request); a read still works.
 */
class EngineWithoutJsonSerializerTest {

    private static final Map<Integer, ProcessEngine> ENGINES = new ConcurrentHashMap<>();

    /** An engine without Spin JSON and with the given string-variable-limit, started once per limit. */
    private static ProcessEngine engine(int limit) {
        return ENGINES.computeIfAbsent(limit, l -> {
            String name = "msgraph-no-spin-" + l;
            StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName(name);
            configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
            configuration.setDatabaseSchemaUpdate("true");
            configuration.setJobExecutorActivate(false);
            configuration.setHistory("full");
            GraphConnectorPlugin graph = new GraphConnectorPlugin();
            graph.setAccounts(Map.of("app", GraphStub.app()));
            graph.setDefaultAccount("app");
            graph.setStringVariableLimit(l);
            configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), graph)); // no Spin
            ProcessEngine engine = configuration.buildProcessEngine();
            for (GraphAction action : GraphAction.values()) {
                engine.getRepositoryService()
                        .createDeployment()
                        .addString(action.id() + ".bpmn", bpmn(action, true))
                        .deploy();
            }
            engine.getRepositoryService()
                    .createDeployment()
                    .addString(
                            "upload-raw.bpmn",
                            bpmn(GraphAction.DRIVE_UPLOAD, false).replace("\"msgraph-drive-upload\"", "\"upload-raw\""))
                    .deploy();
            return engine;
        });
    }

    @AfterAll
    static void stopEngines() {
        ENGINES.values().forEach(ProcessEngine::close);
        ENGINES.clear();
    }

    @BeforeEach
    void resetStubs() {
        GraphStub.reset();
        // one answer for every Graph request: enough for a write, a download (metadata and content) and a list
        GraphStub.SERVER.stubFor(any(urlPathMatching("/v1\\.0/.*"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"item-1\",\"name\":\"a.txt\",\"size\":5,"
                                + "\"webUrl\":\"https://contoso.sharepoint.com/Docs/a.txt\",\"eTag\":\"\\\"1\\\"\","
                                + "\"title\":\"t\",\"parentReference\":{\"driveId\":\"b!d\"},"
                                + "\"file\":{\"mimeType\":\"text/plain\"},\"value\":[]}")));
        GraphStub.SERVER.resetRequests();
    }

    private static String delegate(GraphAction action) {
        String name = switch (action) {
            case MAIL_SEND -> "MailSendDelegate";
            case DRIVE_UPLOAD -> "DriveUploadDelegate";
            case DRIVE_DOWNLOAD -> "DriveDownloadDelegate";
            case DRIVE_LIST -> "DriveListDelegate";
            case TEAMS_POST_MESSAGE -> "TeamsPostMessageDelegate";
            case PLANNER_CREATE_TASK -> "PlannerCreateTaskDelegate";
            case TODO_CREATE_TASK -> "TodoCreateTaskDelegate";
        };
        return "io.github.kthoms.operaton.connector.msgraph.delegate." + name;
    }

    /** The short parameters that make every action a valid call. */
    private static Map<String, Object> parameters(GraphAction action) {
        Map<String, Object> p = new HashMap<>();
        switch (action) {
            case MAIL_SEND -> {
                p.put("user", "robot@contoso.com");
                p.put("to", "a@contoso.com");
                p.put("subject", "s");
                p.put("body", "b");
            }
            case DRIVE_UPLOAD -> {
                p.put("path", "Docs/a.txt");
                p.put("content", "hello");
            }
            case DRIVE_DOWNLOAD -> p.put("itemId", "item-1");
            case DRIVE_LIST -> p.put("path", "Docs");
            case TEAMS_POST_MESSAGE -> {
                p.put("teamId", "team");
                p.put("channelId", "channel");
                p.put("content", "hello");
            }
            case PLANNER_CREATE_TASK -> {
                p.put("planId", "plan");
                p.put("bucketId", "bucket");
                p.put("title", "t");
            }
            case TODO_CREATE_TASK -> {
                p.put("listId", "list");
                p.put("title", "t");
            }
        }
        return p;
    }

    /** One service task with the delegate of {@code action}; every parameter is mapped from a process variable. */
    private static String bpmn(GraphAction action, boolean mapped) {
        StringBuilder inputs = new StringBuilder();
        for (String name : mapped ? parameters(action).keySet() : java.util.Set.<String>of()) {
            inputs.append("<operaton:inputParameter name=\"")
                    .append(name)
                    .append("\">${")
                    .append(name)
                    .append("}</operaton:inputParameter>");
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:operaton=\"http://operaton.org/schema/1.0/bpmn\" id=\"d-" + action.id()
                + "\" targetNamespace=\"http://operaton.org/extensions/msgraph/test\">"
                + "<bpmn:process id=\"" + action.id() + "\" isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\">"
                + "<bpmn:startEvent id=\"start\"/>"
                + "<bpmn:serviceTask id=\"task\" operaton:class=\""
                + (mapped ? delegate(action) : UploadWithStream.class.getName()) + "\">"
                + (mapped
                        ? "<bpmn:extensionElements><operaton:inputOutput>" + inputs
                                + "</operaton:inputOutput></bpmn:extensionElements>"
                        : "")
                + "</bpmn:serviceTask>"
                + "<bpmn:endEvent id=\"end\"/>"
                + "<bpmn:sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"task\"/>"
                + "<bpmn:sequenceFlow id=\"f2\" sourceRef=\"task\" targetRef=\"end\"/>"
                + "</bpmn:process></bpmn:definitions>";
    }

    /**
     * The upload delegate with a content that is no variable: an InputStream cannot be stored as one, so the
     * execution answers {@code getVariablesLocal()} with the content added.
     */
    public static class UploadWithStream
            extends io.github.kthoms.operaton.connector.msgraph.delegate.DriveUploadDelegate {
        static volatile Object content;

        @Override
        public void execute(org.operaton.bpm.engine.delegate.DelegateExecution execution) {
            org.operaton.bpm.engine.delegate.DelegateExecution withContent =
                    (org.operaton.bpm.engine.delegate.DelegateExecution) java.lang.reflect.Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[] {org.operaton.bpm.engine.delegate.DelegateExecution.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("getVariablesLocal")) {
                                    Map<String, Object> all = new HashMap<>(execution.getVariablesLocal());
                                    all.put("content", content);
                                    return all;
                                }
                                try {
                                    return method.invoke(execution, args);
                                } catch (java.lang.reflect.InvocationTargetException e) {
                                    throw e.getCause();
                                }
                            });
            super.execute(withContent);
        }
    }

    private static void start(int limit, GraphAction action, Map<String, Object> overrides) {
        Map<String, Object> variables = parameters(action);
        variables.putAll(overrides);
        engine(limit).getRuntimeService().startProcessInstanceByKey(action.id(), variables);
    }

    private static void assertRefusedBeforeAnyRequest(int limit, GraphAction action, Map<String, Object> overrides) {
        assertThatThrownBy(() -> start(limit, action, overrides))
                .hasStackTraceContaining("Refused the Microsoft Graph action '" + action.id() + "' before the call")
                .hasStackTraceContaining("string-variable-limit is only " + limit)
                .hasStackTraceContaining("needs the Spin JSON serializer in the engine")
                .hasStackTraceContaining("operaton-engine-plugin-spin")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                .hasStackTraceContaining("raise the string-variable-limit to at least");
        assertThat(GraphStub.SERVER.getAllServeEvents())
                .as("no request, not even the token request")
                .isEmpty();
    }

    /**
     * The class table: every action, on an engine without Spin and a limit (10) below any write result. A
     * write is refused before any request; a read is executed. A new action is picked up by {@code
     * GraphAction.values()}, so it cannot be forgotten here (the delegate mapping has no default).
     */
    @ParameterizedTest
    @EnumSource(GraphAction.class)
    void everyWriteIsRefusedBeforeAnyRequestAndEveryReadExecuted(GraphAction action) {
        if (action.writes()) {
            assertRefusedBeforeAnyRequest(10, action, Map.of());
        } else {
            // a read is never refused, even just below the floor: at limit 1023 a write is refused, so a write
            // declared as a read would reach Graph with a non-GET request here
            start(GraphAction.SERVER_TEXT_FLOOR - 1, action, Map.of());
            assertThat(GraphStub.SERVER.getAllServeEvents()).isNotEmpty();
            assertThat(GraphStub.SERVER.getAllServeEvents())
                    .as("only GET requests to the Graph API")
                    .allSatisfy(event -> {
                        if (!event.getRequest().getUrl().contains("/oauth2/")) {
                            assertThat(event.getRequest().getMethod().getName()).isEqualTo("GET");
                        }
                    });
        }
    }

    /** With the default limit and short parameters every action runs without Spin: the result fits a string. */
    @ParameterizedTest
    @EnumSource(GraphAction.class)
    void everyActionRunsWithoutSpinAtTheDefaultLimitWithShortParameters(GraphAction action) {
        start(2000, action, Map.of());
        assertThat(GraphStub.SERVER.getAllServeEvents()).isNotEmpty();
    }

    @Test
    void aLongPlannerTitleIsRefusedAtTheDefaultLimit() {
        assertRefusedBeforeAnyRequest(2000, GraphAction.PLANNER_CREATE_TASK, Map.of("title", "t".repeat(2500)));
    }

    @Test
    void aLongBucketIdAndPlanIdAreEchoedToo() {
        assertRefusedBeforeAnyRequest(2000, GraphAction.PLANNER_CREATE_TASK, Map.of("planId", "p".repeat(2001)));
        GraphStub.SERVER.resetRequests();
        assertRefusedBeforeAnyRequest(2000, GraphAction.PLANNER_CREATE_TASK, Map.of("bucketId", "b".repeat(2001)));
    }

    @Test
    void aLongTodoTitleAndMailUserAreRefusedAtTheDefaultLimit() {
        assertRefusedBeforeAnyRequest(2000, GraphAction.TODO_CREATE_TASK, Map.of("title", "t".repeat(2001)));
        assertRefusedBeforeAnyRequest(2000, GraphAction.MAIL_SEND, Map.of("user", "u".repeat(2001) + "@contoso.com"));
    }

    /** The web URL of an upload holds the percent-encoded path: 200 two-byte characters are 1200 characters. */
    @Test
    void aLongUploadPathIsRefusedBecauseItsEncodedWebUrlIsEchoed() {
        assertRefusedBeforeAnyRequest(2000, GraphAction.DRIVE_UPLOAD, Map.of("path", "é".repeat(200)));
    }

    /** A folder path takes the file name of the content, percent-encoded like the rest, on top of the floor. */
    @Test
    void aFolderPathCountsTheFileNameOfTheContent() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("path", "Docs/");
        parameters.put(
                "content",
                Variables.fileValue("n".repeat(500) + ".txt")
                        .file(new byte[] {1})
                        .create());

        // "Docs/" is 4 characters and a %2F (3), the name 504 unreserved characters
        assertThat(GraphAction.DRIVE_UPLOAD.writeResultLength(GraphStub.app(), parameters))
                .isEqualTo(GraphAction.SERVER_TEXT_FLOOR + 7 + 504);
    }

    @Test
    void aReadHasNoWriteResultAndAShortWriteIsTheFloor() {
        assertThat(GraphAction.DRIVE_LIST.writeResultLength(GraphStub.app(), Map.of()))
                .isZero();
        assertThat(GraphAction.DRIVE_DOWNLOAD.writeResultLength(GraphStub.app(), Map.of()))
                .isZero();
        assertThat(GraphAction.TEAMS_POST_MESSAGE.writeResultLength(GraphStub.app(), Map.of()))
                .isEqualTo(GraphAction.SERVER_TEXT_FLOOR);
    }

    /** The echoed title is the longest text: exactly the limit passes, one more is refused. */
    @Test
    void theLimitItselfPassesAndOneCharacterMoreIsRefused() {
        start(2000, GraphAction.PLANNER_CREATE_TASK, Map.of("title", "t".repeat(2000)));
        assertThat(GraphStub.SERVER.getAllServeEvents()).isNotEmpty();

        GraphStub.SERVER.resetRequests();
        assertRefusedBeforeAnyRequest(2000, GraphAction.PLANNER_CREATE_TASK, Map.of("title", "t".repeat(2001)));
    }

    /** The floor for server-generated values is the boundary where nothing of the caller is echoed. */
    @Test
    void theServerTextFloorItselfPassesAndOneLessIsRefused() {
        start(GraphAction.SERVER_TEXT_FLOOR, GraphAction.TEAMS_POST_MESSAGE, Map.of());
        assertThat(GraphStub.SERVER.getAllServeEvents()).isNotEmpty();

        GraphStub.SERVER.resetRequests();
        assertRefusedBeforeAnyRequest(GraphAction.SERVER_TEXT_FLOOR - 1, GraphAction.TEAMS_POST_MESSAGE, Map.of());
    }

    /** The pre-check must not consume the content: an InputStream is read once, by the upload. */
    @Test
    void aFolderPathUploadsTheStreamedContentUnderItsMapName() {
        byte[] bytes = "report-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Map<String, Object> content = new HashMap<>();
        content.put("content", new java.io.ByteArrayInputStream(bytes));
        content.put("name", "report.pdf");
        UploadWithStream.content = content;
        Map<String, Object> variables = Map.of("path", "Docs/");

        engine(2000).getRuntimeService().startProcessInstanceByKey("upload-raw", variables);

        List<com.github.tomakehurst.wiremock.verification.LoggedRequest> puts =
                GraphStub.SERVER.findAll(com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor(
                        urlPathMatching(".*/Docs/report\\.pdf:/content")));
        assertThat(puts).hasSize(1);
        assertThat(puts.get(0).getBody()).isEqualTo(bytes).isNotEmpty();
    }

    @Test
    void fileNameResolvesWithoutReadingTheStream() {
        java.io.InputStream in = new java.io.ByteArrayInputStream(new byte[] {1, 2, 3});
        Map<String, Object> named = Map.of("content", in, "name", "x.pdf");
        assertThat(io.github.kthoms.operaton.connector.msgraph.internal.GraphContent.fileName("op", "what", named))
                .isEqualTo("x.pdf");
        assertThat(io.github.kthoms.operaton.connector.msgraph.internal.GraphContent.fileName(
                        "op", "what", Map.of("content", in)))
                .isNull();
        assertThat(in).hasSameClassAs(new java.io.ByteArrayInputStream(new byte[0]));
        assertThat(io.github.kthoms.operaton.connector.msgraph.internal.GraphContent.fileName(
                        "op",
                        "what",
                        Variables.fileValue("f.txt").file(new byte[] {1}).create()))
                .isEqualTo("f.txt");
        assertThatThrownBy(() ->
                        io.github.kthoms.operaton.connector.msgraph.internal.GraphContent.fileName("op", "what", 42))
                .isInstanceOf(GraphException.class);
    }

    @Test
    void encodedLengthCountsEveryCharacterThatIsNotUnreservedAsPercentEscapes() {
        assertThat(GraphAction.encodedLength("aZ09-._~")).isEqualTo(8);
        assertThat(GraphAction.encodedLength("/")).isEqualTo(3);
        assertThat(GraphAction.encodedLength(" ")).isEqualTo(3);
        assertThat(GraphAction.encodedLength("\u00e9")).isEqualTo(6);
        assertThat(GraphAction.encodedLength("\uD83D\uDE00")).isEqualTo(12);
    }

    @Test
    void mailSendWithoutUserCountsTheDefaultUser() {
        Map<String, Object> parameters = new HashMap<>();
        GraphAccountConfig config = GraphStub.app();
        config.setDefaultUser("u".repeat(2001) + "@contoso.com");
        assertThat(GraphAction.MAIL_SEND.writeResultLength(config, parameters)).isEqualTo(2001 + 12);

        config.setDefaultUser("robot@contoso.com");
        assertThat(GraphAction.MAIL_SEND.writeResultLength(config, parameters))
                .isEqualTo(GraphAction.SERVER_TEXT_FLOOR);

        config.setDefaultUser(null);
        assertThatThrownBy(() -> GraphAction.MAIL_SEND.writeResultLength(config, parameters))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("no default-user");
    }
}
