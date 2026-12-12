/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sftp.inbound.SftpInboundPoller;
import io.github.kthoms.operaton.connector.sftp.inbound.SftpInboundSettings;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real SFTP server: the default 2000 (the
 * width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A delegate's text result up to
 * the limit is a string variable, one character more is a JSON object value, and so is a long path of an inbound
 * file; a limit outside 1 to 4000 stops the engine at startup; a change of the server whose result might not fit is
 * refused before the call when the engine cannot store a JSON object value, a read never is.
 */
class StringVariableLimitEngineTest {

    private static final List<SftpConnectorPlugin> PLUGINS = new ArrayList<>();

    static ProcessEngine defaultLimit;
    static ProcessEngine raisedLimit;
    static ProcessEngine noSpin;

    @BeforeAll
    static void engines() {
        SftpContainerSupport.ensureStarted();
        defaultLimit = engine("sftp-limit-default", null, true);
        raisedLimit = engine("sftp-limit-raised", 4000, true);
        noSpin = engine("sftp-limit-nospin", null, false);
    }

    @AfterAll
    static void stop() {
        defaultLimit.close();
        raisedLimit.close();
        noSpin.close();
        PLUGINS.forEach(SftpConnectorPlugin::close);
    }

    private static SftpConnectorPlugin plugin(Integer limit) {
        SftpConnectorPlugin plugin = new SftpConnectorPlugin();
        plugin.setServers(Map.of("main", SftpContainerSupport.demo()));
        plugin.setDefaultServer("main");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, SftpConnectorPlugin plugin, boolean spin) {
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
        SftpConnectorPlugin plugin = plugin(limit);
        PLUGINS.add(plugin);
        ProcessEngine engine = build(name, plugin, spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/sftp-limit-mkdir.bpmn")
                .addClasspathResource("bpmn/sftp-limit-list.bpmn")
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
        try (SftpServer server = new SftpServer("assert", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            return session.exists(path);
        }
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1900, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? defaultLimit : raisedLimit;
        String path = pathOfLength(length);

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("sftp-limit-mkdir", Map.of("target", json(path)));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "sftpPath");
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
                        .variableName("sftpPath")
                        .singleResult()
                        .getValue())
                .isEqualTo(path);
        assertThat(exists(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        SftpConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("sftp-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        SftpConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("sftp-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String path = pathOfLength(2001);

        assertThatThrownBy(() -> noSpin.getRuntimeService()
                        .startProcessInstanceByKey("sftp-limit-mkdir", Map.of("target", path)))
                .hasStackTraceContaining("Refused the SFTP operation 'sftp-mkdir' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 2000")
                .hasStackTraceContaining("raise the string-variable-limit to at least 2001 (at most 4000)")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(exists(path)).as("the directory must not have been created").isFalse();
    }

    @Test
    void aChangeWhoseResultFitsTheLimitRunsWithoutSpin() {
        // a mkdir returns its path unchanged: a path of exactly the limit fits, no serializer is needed
        String path = pathOfLength(2000);

        ProcessInstance instance =
                noSpin.getRuntimeService().startProcessInstanceByKey("sftp-limit-mkdir", Map.of("target", path));

        TypedValue stored = noSpin.getRuntimeService().getVariableTyped(instance.getId(), "sftpPath");
        assertThat(stored).isInstanceOf(StringValue.class);
        assertThat(exists(path)).isTrue();
    }

    @Test
    void aReadIsNeverRefusedAndOnlyItsStoringFailsLoudly() {
        String dir = "/data/" + UUID.randomUUID().toString().substring(0, 8);
        try (SftpServer server = new SftpServer("arrange", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            for (int i = 0; i < 12; i++) {
                session.put(dir + "/" + i + "-" + "n".repeat(200), new byte[] {1}, true, true, true, null);
            }
        }

        assertThatThrownBy(() ->
                        noSpin.getRuntimeService().startProcessInstanceByKey("sftp-limit-list", Map.of("path", dir)))
                .hasStackTraceContaining("Cannot store a text of")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the SFTP operation"));
    }

    @Test
    void aListingOverTheLimitIsAJsonObjectValueWithSpin() {
        String dir = "/data/" + UUID.randomUUID().toString().substring(0, 8);
        try (SftpServer server = new SftpServer("arrange", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            for (int i = 0; i < 12; i++) {
                session.put(dir + "/" + i + "-" + "n".repeat(200), new byte[] {1}, true, true, true, null);
            }
        }

        ProcessInstance instance =
                defaultLimit.getRuntimeService().startProcessInstanceByKey("sftp-limit-list", Map.of("path", dir));

        TypedValue stored = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "sftpNamesJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat((String) stored.getValue()).hasSizeGreaterThan(2000).startsWith("[\"0-nnn");
    }

    @Test
    void anInboundFileWithAPathOverTheLimitStartsTheProcessWithAJsonObjectValue() {
        String directory = pathOfLength(2100);
        String file = directory + "/order-1.csv";
        upload(file);
        SftpInboundPoller poller = new SftpInboundPoller(
                new SftpServer("inbound", SftpContainerSupport.demo()),
                inbound(directory),
                defaultLimit.getRuntimeService(),
                2000);

        assertThat(poller.pollOnce()).isEqualTo(1);

        ProcessInstance instance = defaultLimit
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("order-file")
                .singleResult();
        TypedValue path = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "sftpPath");
        assertThat(path).isInstanceOf(ObjectValue.class);
        assertThat(path.getValue()).isEqualTo(file);
        TypedValue folder = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "sftpDirectory");
        assertThat(folder).isInstanceOf(ObjectValue.class);
        assertThat(folder.getValue()).isEqualTo(directory);
        TypedValue name = defaultLimit.getRuntimeService().getVariableTyped(instance.getId(), "sftpFileName");
        assertThat(name).isInstanceOf(StringValue.class);
        defaultLimit.getRuntimeService().deleteProcessInstance(instance.getId(), "test done");
    }

    @Test
    void anInboundFileThatNeedsAJsonObjectValueFailsLoudlyAndStaysWhenTheEngineHasNoSerializer() {
        String directory = pathOfLength(2100);
        upload(directory + "/order-2.csv");
        SftpInboundPoller poller = new SftpInboundPoller(
                new SftpServer("inbound", SftpContainerSupport.demo()), inbound(directory), noSpin.getRuntimeService());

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

    private static SftpInboundSettings inbound(String directory) {
        return SftpInboundSettings.builder("limit")
                .directory(directory)
                .stablePolls(1)
                .completion(SftpInboundSettings.Completion.DELETE)
                .content(SftpInboundSettings.Content.METADATA)
                .processDefinitionKey("order-file")
                .build();
    }

    private static void upload(String path) {
        try (SftpServer server = new SftpServer("arrange", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            session.put(path, "id;qty\n1;2\n".getBytes(StandardCharsets.UTF_8), true, true, true, null);
        }
    }

    private static String stackText(Throwable e) {
        StringWriter text = new StringWriter();
        e.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
