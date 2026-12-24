/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundPoller;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real WebDAV server: the default 2000 (the
 * width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A delegate's text result up to
 * the limit is a string variable, one character more is a JSON object value, and so is a long path of an inbound
 * file; a limit outside 1 to 4000 stops the engine at startup; a change of the server whose result might not fit is
 * refused before the call when the engine cannot store a JSON object value, a read never is.
 */
class StringVariableLimitEngineTest {

    private static final List<WebdavPlugin> PLUGINS = new ArrayList<>();

    static ProcessEngine defaultLimit;
    static ProcessEngine raisedLimit;
    static ProcessEngine noSpin;

    @BeforeAll
    static void engines() {
        WebdavContainerSupport.ensureStarted();
        defaultLimit = engine("webdav-limit-default", null, true);
        raisedLimit = engine("webdav-limit-raised", 4000, true);
        noSpin = engine("webdav-limit-nospin", null, false);
    }

    @AfterAll
    static void stop() {
        defaultLimit.close();
        raisedLimit.close();
        noSpin.close();
        PLUGINS.forEach(WebdavPlugin::close);
    }

    private static WebdavPlugin plugin(Integer limit) {
        WebdavPlugin plugin = new WebdavPlugin();
        plugin.setServers(Map.of("main", WebdavContainerSupport.demo()));
        plugin.setDefaultServer("main");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, WebdavPlugin plugin, boolean spin) {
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
        WebdavPlugin plugin = plugin(limit);
        PLUGINS.add(plugin);
        ProcessEngine engine = build(name, plugin, spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/webdav-limit-mkcol.bpmn")
                .addClasspathResource("bpmn/webdav-limit-list.bpmn")
                .addClasspathResource("bpmn/inbound-processes.bpmn")
                .deploy();
        return engine;
    }

    /** A path below a fresh collection with exactly {@code length} characters, built from segments of at most 200. */
    private static String pathOfLength(int length) {
        StringBuilder path =
                new StringBuilder("/" + UUID.randomUUID().toString().substring(0, 8));
        while (path.length() < length) {
            int segment = Math.min(200, length - path.length() - 1);
            path.append('/').append("s".repeat(segment));
        }
        assertThat(path.toString()).hasSize(length);
        return path.toString();
    }

    /** A long value for a start variable: a string variable of more than 4000 characters would not be storable. */
    private static ObjectValue json(String text) {
        return Variables.objectValue(text)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1900, true",
        "default, 2000, true",
        "default, 2001, false",
        "default, 2048, false",
        "raised, 2001, true",
        "raised, 2048, true"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? defaultLimit : raisedLimit;
        String path = pathOfLength(length);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("webdav-limit-mkcol", Map.of("target", json(path)));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "webdavPath");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(path);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("webdavPath")
                        .singleResult()
                        .getValue())
                .isEqualTo(path);
        assertThat(WebdavContainerSupport.isDirectory(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        WebdavPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("webdav-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        WebdavPlugin plugin = plugin(limit);
        ProcessEngine engine = build("webdav-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aListingOverTheRaisedLimitIsAJsonObjectValueToo() {
        String dir = "/" + UUID.randomUUID().toString().substring(0, 8);
        try (WebdavServer server = new WebdavServer("arrange", WebdavContainerSupport.demo())) {
            for (int i = 0; i < 22; i++) {
                server.open().put(dir + "/" + i + "-" + "n".repeat(200), new byte[] {1}, true, true);
            }
        }

        ProcessInstance instance =
                raisedLimit.getRuntimeService().startProcessInstanceByKey("webdav-limit-list", Map.of("path", dir));

        TypedValue stored = raisedLimit.getRuntimeService().getVariableTyped(instance.getId(), "webdavNamesJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat((String) stored.getValue()).hasSizeGreaterThan(4000);
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String path = pathOfLength(2001);

        assertThatThrownBy(() -> noSpin.getRuntimeService()
                        .startProcessInstanceByKey("webdav-limit-mkcol", Map.of("target", path)))
                .hasStackTraceContaining("Refused the WebDAV operation 'webdav-mkcol' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 2000")
                .hasStackTraceContaining("raise the string-variable-limit to at least 2002 (at most 4000)")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(WebdavContainerSupport.exists(path))
                .as("the collection must not have been created")
                .isFalse();
    }

    @Test
    void aChangeWhoseResultFitsTheLimitRunsWithoutSpin() {
        // the pre-call check counts the normalized path as the given one plus a leading slash, so a path of
        // limit - 1 characters is the longest that is let through without a serializer
        String path = pathOfLength(1999);

        ProcessInstance instance =
                noSpin.getRuntimeService().startProcessInstanceByKey("webdav-limit-mkcol", Map.of("target", path));

        TypedValue stored = noSpin.getRuntimeService().getVariableTyped(instance.getId(), "webdavPath");
        assertThat(stored).isInstanceOf(StringValue.class);
        assertThat(WebdavContainerSupport.isDirectory(path)).isTrue();
    }

    private static String listingDirectory() {
        String dir = "/" + UUID.randomUUID().toString().substring(0, 8);
        try (WebdavServer server = new WebdavServer("arrange", WebdavContainerSupport.demo())) {
            for (int i = 0; i < 12; i++) {
                server.open().put(dir + "/" + i + "-" + "n".repeat(200), new byte[] {1}, true, true);
            }
        }
        return dir;
    }

    @Test
    void aReadIsNeverRefusedAndOnlyItsStoringFailsLoudly() {
        String dir = listingDirectory();

        assertThatThrownBy(() ->
                        noSpin.getRuntimeService().startProcessInstanceByKey("webdav-limit-list", Map.of("path", dir)))
                .hasStackTraceContaining("Cannot store a text of")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the WebDAV operation"));
    }

    @Test
    void aListingOverTheLimitIsAJsonObjectValueWithSpin() {
        String dir = listingDirectory();

        ProcessInstance instance =
                defaultLimit.getRuntimeService().startProcessInstanceByKey("webdav-limit-list", Map.of("path", dir));

        TypedValue stored = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "webdavNamesJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat((String) stored.getValue()).hasSizeGreaterThan(2000).contains("\"0-nnn");
    }

    @Test
    void anInboundFileWithAPathOverTheLimitStartsTheProcessWithAJsonObjectValue() {
        String directory = pathOfLength(2030);
        String file = directory + "/order-1.csv";
        upload(file);
        WebdavInboundPoller poller = new WebdavInboundPoller(
                registry(defaultLimit), null, inbound(directory), defaultLimit.getRuntimeService());

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = defaultLimit
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .singleResult();
        TypedValue path = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "webdavPath");
        assertThat(path).isInstanceOf(ObjectValue.class);
        assertThat(path.getValue()).isEqualTo(file);
        TypedValue folder = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "webdavDirectory");
        assertThat(folder).isInstanceOf(ObjectValue.class);
        assertThat(folder.getValue()).isEqualTo(directory);
        TypedValue name = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "webdavFileName");
        assertThat(name).isInstanceOf(StringValue.class);
        defaultLimit.getRuntimeService().deleteProcessInstance(instance.getId(), "test done");
    }

    @Test
    void anInboundFileThatNeedsAJsonObjectValueFailsLoudlyAndStaysWhenTheEngineHasNoSerializer() {
        String directory = pathOfLength(2030);
        upload(directory + "/order-2.csv");
        WebdavInboundPoller poller =
                new WebdavInboundPoller(registry(noSpin), null, inbound(directory), noSpin.getRuntimeService());

        assertThat(poller.pollOnce()).isZero();

        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(WebdavContainerSupport.exists(directory + "/order-2.csv"))
                .as("a failed file stays for the retry")
                .isTrue();
        assertThat(noSpin.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("order-file")
                        .count())
                .isZero();
    }

    private static WebdavServerRegistry registry(ProcessEngine engine) {
        int index = engine == defaultLimit ? 0 : engine == raisedLimit ? 1 : 2;
        return PLUGINS.get(index).getRegistry();
    }

    private static WebdavInboundSettings inbound(String directory) {
        return WebdavInboundSettings.builder("limit")
                .directory(directory)
                .stablePolls(1)
                .completion(WebdavInboundSettings.Completion.DELETE)
                .content(WebdavInboundSettings.Content.METADATA)
                .processDefinitionKey("order-file")
                .build();
    }

    private static void upload(String path) {
        try (WebdavServer server = new WebdavServer("arrange", WebdavContainerSupport.demo())) {
            server.open().put(path, "id;qty\n1;2\n".getBytes(StandardCharsets.UTF_8), true, true);
        }
    }

    private static String stackText(Throwable e) {
        StringWriter text = new StringWriter();
        e.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
