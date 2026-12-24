/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.inbound.FtpInboundPoller;
import io.github.kthoms.operaton.connector.ftp.inbound.FtpInboundSettings;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real FTP server: the default is 2000 (the
 * width of ACT_RU_VARIABLE.TEXT_ on Oracle), the maximum 4000 (the other databases); the switch is tested with two
 * smaller limits, see {@link #SMALL}. A delegate's text result up to
 * the limit is a string variable, one character more is a JSON object value, and so is a long path of an inbound
 * file; a limit outside 1 to 4000 stops the engine at startup; a change of the server whose result might not fit is
 * refused before the call when the engine cannot store a JSON object value, a read never is.
 */
class StringVariableLimitEngineTest {

    private static final List<FtpConnectorPlugin> PLUGINS = new ArrayList<>();

    /**
     * The limits the engines of this test run with. The production default (2000) and maximum (4000) are longer than
     * the command line of the embedded Apache MINA server (1024 characters) takes, and a path is what an FTP result
     * variable is made of, so the engines run with two smaller limits that exercise the same switch from a string to
     * a JSON object value; the default itself is pinned in {@link #theDefaultLimitIs2000}.
     */
    private static final int SMALL = 400;

    private static final int LARGE = 800;

    static ProcessEngine smallLimit;
    static ProcessEngine largeLimit;
    static ProcessEngine noSpin;

    @BeforeAll
    static void engines() {
        FtpTestSupport.ensureStarted();
        smallLimit = engine("ftp-limit-small", SMALL, true);
        largeLimit = engine("ftp-limit-large", LARGE, true);
        noSpin = engine("ftp-limit-nospin", SMALL, false);
    }

    @AfterAll
    static void stop() {
        smallLimit.close();
        largeLimit.close();
        noSpin.close();
        PLUGINS.forEach(FtpConnectorPlugin::close);
    }

    private static FtpConnectorPlugin plugin(Integer limit) {
        FtpConnectorPlugin plugin = new FtpConnectorPlugin();
        plugin.setServers(Map.of("main", FtpTestSupport.demo()));
        plugin.setDefaultServer("main");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, FtpConnectorPlugin plugin, boolean spin) {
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
        FtpConnectorPlugin plugin = plugin(limit);
        PLUGINS.add(plugin);
        ProcessEngine engine = build(name, plugin, spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/ftp-limit-mkdir.bpmn")
                .addClasspathResource("bpmn/ftp-limit-list.bpmn")
                .addClasspathResource("bpmn/inbound-processes.bpmn")
                .deploy();
        return engine;
    }

    /** A path below a fresh directory of the demo user with exactly {@code length} characters. */
    private static String pathOfLength(int length) {
        StringBuilder path =
                new StringBuilder("/data/" + UUID.randomUUID().toString().substring(0, 8));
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

    private static boolean exists(String path) {
        try (FtpServer server = new FtpServer("assert", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            return session.exists(path);
        }
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({"small, 390, true", "small, 400, true", "small, 401, false", "large, 800, true", "large, 801, false"})
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "small".equals(engineName) ? smallLimit : largeLimit;
        String path = pathOfLength(length);

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("ftp-limit-mkdir", Map.of("target", json(path)));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "ftpPath");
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
                        .variableName("ftpPath")
                        .singleResult()
                        .getValue())
                .isEqualTo(path);
        assertThat(exists(path)).isTrue();
    }

    @Test
    void theDefaultLimitIs2000() {
        FtpConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("ftp-limit-default", plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(2000);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        FtpConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("ftp-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        FtpConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("ftp-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String path = pathOfLength(401);

        assertThatThrownBy(() ->
                        noSpin.getRuntimeService().startProcessInstanceByKey("ftp-limit-mkdir", Map.of("target", path)))
                .hasStackTraceContaining("Refused the FTP operation 'ftp-mkdir' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 400")
                .hasStackTraceContaining("raise the string-variable-limit to at least 401 (at most 4000)")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(exists(path)).as("the directory must not have been created").isFalse();
    }

    @Test
    void aChangeWhoseResultFitsTheLimitRunsWithoutSpin() {
        // a mkdir returns its path unchanged: a path of exactly the limit fits, no serializer is needed
        String path = pathOfLength(400);

        ProcessInstance instance =
                noSpin.getRuntimeService().startProcessInstanceByKey("ftp-limit-mkdir", Map.of("target", path));

        TypedValue stored = noSpin.getRuntimeService().getVariableTyped(instance.getId(), "ftpPath");
        assertThat(stored).isInstanceOf(StringValue.class);
        assertThat(exists(path)).isTrue();
    }

    @Test
    void aReadIsNeverRefusedAndOnlyItsStoringFailsLoudly() {
        String dir = "/data/" + UUID.randomUUID().toString().substring(0, 8);
        try (FtpServer server = new FtpServer("arrange", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            for (int i = 0; i < 12; i++) {
                session.put(dir + "/" + i + "-" + "n".repeat(200), new byte[] {1}, true, true, true);
            }
        }

        assertThatThrownBy(() ->
                        noSpin.getRuntimeService().startProcessInstanceByKey("ftp-limit-list", Map.of("path", dir)))
                .hasStackTraceContaining("Cannot store a text of")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the FTP operation"));
    }

    @Test
    void aListingOverTheLimitIsAJsonObjectValueWithSpin() {
        String dir = "/data/" + UUID.randomUUID().toString().substring(0, 8);
        try (FtpServer server = new FtpServer("arrange", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            for (int i = 0; i < 12; i++) {
                session.put(dir + "/" + i + "-" + "n".repeat(200), new byte[] {1}, true, true, true);
            }
        }

        ProcessInstance instance =
                smallLimit.getRuntimeService().startProcessInstanceByKey("ftp-limit-list", Map.of("path", dir));

        TypedValue stored = smallLimit.getRuntimeService().getVariableTyped(instance.getId(), "ftpNamesJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat((String) stored.getValue()).hasSizeGreaterThan(SMALL).startsWith("[\"0-nnn");
    }

    @Test
    void anInboundFileWithAPathOverTheLimitStartsTheProcessWithAJsonObjectValue() {
        String directory = pathOfLength(450);
        String file = directory + "/order-1.csv";
        upload(file);
        FtpInboundPoller poller = new FtpInboundPoller(
                new FtpServer("inbound", FtpTestSupport.demo()),
                inbound(directory),
                smallLimit.getRuntimeService(),
                SMALL);

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = smallLimit
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .singleResult();
        TypedValue path = smallLimit.getRuntimeService().getVariableTyped(instance.getId(), "ftpPath");
        assertThat(path).isInstanceOf(ObjectValue.class);
        assertThat(path.getValue()).isEqualTo(file);
        TypedValue folder = smallLimit.getRuntimeService().getVariableTyped(instance.getId(), "ftpDirectory");
        assertThat(folder).isInstanceOf(ObjectValue.class);
        assertThat(folder.getValue()).isEqualTo(directory);
        TypedValue name = smallLimit.getRuntimeService().getVariableTyped(instance.getId(), "ftpFileName");
        assertThat(name).isInstanceOf(StringValue.class);
        smallLimit.getRuntimeService().deleteProcessInstance(instance.getId(), "test done");
    }

    @Test
    void anInboundFileThatNeedsAJsonObjectValueFailsLoudlyAndStaysWhenTheEngineHasNoSerializer() {
        String directory = pathOfLength(450);
        upload(directory + "/order-2.csv");
        FtpInboundPoller poller = new FtpInboundPoller(
                new FtpServer("inbound", FtpTestSupport.demo()), inbound(directory), noSpin.getRuntimeService(), SMALL);

        assertThat(poller.pollOnce()).isZero();

        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(exists(directory + "/order-2.csv"))
                .as("a failed file stays for the retry")
                .isTrue();
        assertThat(noSpin.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("order-file")
                        .count())
                .isZero();
    }

    private static FtpInboundSettings inbound(String directory) {
        return FtpInboundSettings.builder("limit")
                .directory(directory)
                .stablePolls(1)
                .completion(FtpInboundSettings.Completion.DELETE)
                .content(FtpInboundSettings.Content.METADATA)
                .processDefinitionKey("order-file")
                .build();
    }

    private static void upload(String path) {
        try (FtpServer server = new FtpServer("arrange", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            session.put(path, "id;qty\n1;2\n".getBytes(StandardCharsets.UTF_8), true, true, true);
        }
    }

    private static String stackText(Throwable e) {
        StringWriter text = new StringWriter();
        e.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
