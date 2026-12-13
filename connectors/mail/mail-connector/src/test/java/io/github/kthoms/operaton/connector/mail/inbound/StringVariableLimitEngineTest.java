/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mail.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mail.MailConnectorException;
import io.github.kthoms.operaton.connector.mail.MailConnectorPlugin;
import io.github.kthoms.operaton.connector.mail.MailServerSupport;
import io.github.kthoms.operaton.connector.mail.config.MailSettings;
import io.github.kthoms.operaton.connector.mail.service.MailService;
import jakarta.mail.Flags.Flag;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against an in-JVM IMAP server (GreenMail): the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The text of a
 * mail up to the limit is a string variable, one character more is a JSON object value, and a mail is never refused
 * for its length; a limit outside 1 to 4000 stops the engine at startup; an engine without a JSON serializer fails the
 * mail loudly (flagged, counted) instead of storing a truncated or empty value.
 */
class StringVariableLimitEngineTest {

    static ProcessEngine defaultLimit;
    static ProcessEngine raisedLimit;
    static ProcessEngine noSpin;
    static MailConnectorPlugin defaultPlugin;
    static MailConnectorPlugin raisedPlugin;
    static MailConnectorPlugin noSpinPlugin;

    private MailServerSupport server;

    @BeforeAll
    static void engines() {
        defaultPlugin = plugin(null);
        raisedPlugin = plugin(4000);
        noSpinPlugin = plugin(null);
        defaultLimit = build("mail-limit-default", defaultPlugin, true);
        raisedLimit = build("mail-limit-raised", raisedPlugin, true);
        noSpin = build("mail-limit-nospin", noSpinPlugin, false);
    }

    @AfterAll
    static void stop() {
        defaultLimit.close();
        raisedLimit.close();
        noSpin.close();
    }

    @BeforeEach
    void startServer() {
        server = new MailServerSupport();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    private static MailConnectorPlugin plugin(Integer limit) {
        MailConnectorPlugin plugin = new MailConnectorPlugin();
        plugin.setConfigLocation("classpath:mail-config.properties");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, MailConnectorPlugin plugin, boolean spin) {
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
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/mail-limit.bpmn")
                .deploy();
        return engine;
    }

    private static MailInboundPoller poller(ProcessEngine engine, MailConnectorPlugin plugin) {
        return new MailInboundPoller(
                plugin.getMailService(),
                InboundSettings.builder()
                        .pollInterval(Duration.ofMillis(200))
                        .route(MailRoute.builder("limit")
                                .processDefinitionKey("mail-limit")
                                .build())
                        .build(),
                engine.getRuntimeService());
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string)
            throws Exception {
        ProcessEngine engine = "default".equals(engineName) ? defaultLimit : raisedLimit;
        MailConnectorPlugin plugin = "default".equals(engineName) ? defaultPlugin : raisedPlugin;
        String text = "t".repeat(length);
        String subject = "s".repeat(length);
        server.deliver("Alice <alice@example.org>", subject, text);

        assertThat(poller(engine, plugin).pollOnce()).isEqualTo(1);

        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("mail-limit")
                .singleResult();
        for (String variable : new String[] {"mailText", "mailSubject"}) {
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), variable);
            if (string) {
                assertThat(stored).as(variable).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).as(variable).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(((String) stored.getValue()).strip()).isEqualTo(variable.equals("mailText") ? text : subject);
        }
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("mailText")
                        .singleResult()
                        .getValue())
                .isNotNull();
        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "test done");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        MailConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("mail-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        MailConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("mail-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getMailService().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void aServiceThatCarriesAnotherLimitThanThePluginIsRefused() {
        MailConnectorPlugin plugin =
                new MailConnectorPlugin(new MailService(MailSettings.load("classpath:mail-config.properties"), 3000));
        plugin.setStringVariableLimit(2500);

        assertThatThrownBy(() -> build("mail-limit-conflict", plugin, true))
                .hasMessageContaining("The plugin's string-variable-limit 2500 differs from the limit 3000");
    }

    @Test
    void aMailThatNeedsAJsonObjectValueFailsLoudlyWhenTheEngineHasNoSerializer() throws Exception {
        server.deliver("Alice <alice@example.org>", "long", "t".repeat(2001));
        MailInboundPoller poller = poller(noSpin, noSpinPlugin);

        assertThat(poller.pollOnce()).isZero();

        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(noSpin.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(server.greenMail()
                        .getManagers()
                        .getImapHostManager()
                        .getInbox(server.greenMail().getUserManager().getUserByEmail(MailServerSupport.USER))
                        .getMessages()
                        .get(0)
                        .isSet(Flag.FLAGGED))
                .as("a failed mail is flagged for the retry")
                .isTrue();
    }

    @Test
    void aShortMailRunsWithoutSpin() throws Exception {
        server.deliver("Alice <alice@example.org>", "short", "t".repeat(2000));

        assertThat(poller(noSpin, noSpinPlugin).pollOnce()).isEqualTo(1);

        ProcessInstance instance = noSpin.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("mail-limit")
                .singleResult();
        TypedValue stored = noSpin.getRuntimeService().getVariableTyped(instance.getId(), "mailText");
        assertThat(stored).isInstanceOf(StringValue.class);
        noSpin.getRuntimeService().deleteProcessInstance(instance.getId(), "test done");
    }
}
