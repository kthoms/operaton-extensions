/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.sms.AbstractSmsEngineTest.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * The edge of the "refuse before the call" bound of {@link SmsSender#longestResultText}, on an engine without the
 * Spin JSON serializer: a string-variable-limit equal to the bound sends (the provider is called), one less refuses
 * with no request at all, for the connector (every provider, because it cannot convert) and for the delegate. The
 * bound is the 112 characters of the reference, or with the HTTP gateway's assumed 255 character id and status.
 */
class SmsResultBoundEdgeTest {

    private static final String TO = "+4915112345678";
    private static final String TWILIO_MESSAGES =
            "/2010-04-01/Accounts/" + TestProviders.TWILIO_ACCOUNT_SID + "/Messages.json";
    private static final Map<Integer, ProcessEngine> ENGINES = new ConcurrentHashMap<>();

    private static ProcessEngine engine(int limit) {
        return ENGINES.computeIfAbsent(limit, l -> {
            SmsConnectorPlugin plugin = new SmsConnectorPlugin();
            plugin.setProviders(Map.of(
                    "gateway", TestProviders.gateway(),
                    "twilio", TestProviders.twilio(),
                    "vonage", TestProviders.vonage()));
            plugin.setDefaultConfig("gateway");
            plugin.setStringVariableLimit(l);
            StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
            String name = "sms-bound-edge-" + l;
            configuration.setProcessEngineName(name);
            configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
            configuration.setDatabaseSchemaUpdate("true");
            configuration.setJobExecutorActivate(false);
            configuration.setHistory("full");
            configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
            ProcessEngine built = configuration.buildProcessEngine();
            built.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/sms-delegate.bpmn")
                    .addClasspathResource("bpmn/sms-delegate-config.bpmn")
                    .addClasspathResource("bpmn/sms-roundtrip.bpmn")
                    .deploy();
            return built;
        });
    }

    @AfterAll
    static void stop() {
        ENGINES.values().forEach(ProcessEngine::close);
        ENGINES.clear();
    }

    @BeforeEach
    void stubProviders() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"gw-1\",\"status\":\"queued\"}")));
        WIREMOCK.stubFor(post(urlEqualTo(TWILIO_MESSAGES))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"SM" + "0".repeat(32) + "\",\"status\":\"queued\"}")));
        WIREMOCK.stubFor(post(urlEqualTo("/sms/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"message-count\":\"1\",\"messages\":[{\"message-id\":\"V-1\",\"status\":\"0\"}]}")));
    }

    /** config, bound: the longest result text of an IMMEDIATE send through that provider. */
    @ParameterizedTest(name = "connector through {0}: bound {1}")
    @CsvSource({"gateway,255", "twilio,112", "vonage,112"})
    void theConnectorSendsAtTheBoundAndRefusesOneBelowWithoutARequest(String config, int bound) {
        runRoundtrip(engine(bound), config);
        assertThat(WIREMOCK.getAllServeEvents()).as("limit = bound sends").hasSize(1);

        WIREMOCK.resetRequests();
        ProcessEngine below = engine(bound - 1);
        assertThatThrownBy(() -> runRoundtrip(below, config))
                .hasStackTraceContaining("Refused connector 'sms-send' before the call")
                .hasStackTraceContaining("may hold a text of " + bound + " characters")
                .hasStackTraceContaining("string-variable-limit is only " + (bound - 1));
        assertThat(WIREMOCK.getAllServeEvents())
                .as("limit = bound - 1: no request")
                .isEmpty();
        assertThat(below.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @ParameterizedTest(name = "delegate through the gateway: bound {0}")
    @CsvSource({"255"})
    void theDelegateSendsAtTheBoundAndRefusesOneBelowWithoutARequest(int bound) {
        engine(bound).getRuntimeService().startProcessInstanceByKey("sms-delegate", Map.of("to", TO));
        assertThat(WIREMOCK.getAllServeEvents()).as("limit = bound sends").hasSize(1);

        WIREMOCK.resetRequests();
        ProcessEngine below = engine(bound - 1);
        assertThatThrownBy(() -> below.getRuntimeService().startProcessInstanceByKey("sms-delegate", Map.of("to", TO)))
                .hasStackTraceContaining("Refused the SMS operation 'sms-send' before the call")
                .hasStackTraceContaining("string-variable-limit is only " + (bound - 1));
        assertThat(WIREMOCK.getAllServeEvents())
                .as("limit = bound - 1: no request")
                .isEmpty();
    }

    /** TEST-9: the delegate through Twilio and Vonage, whose longest result text is the 112 characters of the reference. */
    @ParameterizedTest(name = "delegate through {0}: bound {1}")
    @CsvSource({"twilio,112", "vonage,112"})
    void theDelegateSendsAtTheBoundOf112AndRefusesOneBelowWithoutARequestForTwilioAndVonage(String config, int bound) {
        engine(bound)
                .getRuntimeService()
                .startProcessInstanceByKey("sms-delegate-config", Map.of("to", TO, "cfg", config));
        assertThat(WIREMOCK.getAllServeEvents()).as("limit = bound sends").hasSize(1);

        WIREMOCK.resetRequests();
        ProcessEngine below = engine(bound - 1);
        assertThatThrownBy(() -> below.getRuntimeService()
                        .startProcessInstanceByKey("sms-delegate-config", Map.of("to", TO, "cfg", config)))
                .hasStackTraceContaining("Refused the SMS operation 'sms-send' before the call")
                .hasStackTraceContaining("may hold a text of " + bound + " characters")
                .hasStackTraceContaining("string-variable-limit is only " + (bound - 1));
        assertThat(WIREMOCK.getAllServeEvents())
                .as("limit = bound - 1: no request")
                .isEmpty();
        assertThat(below.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    /** JOB mode: nothing is called now, the bound is the 112 characters of the reference (the provider id is shorter). */
    @ParameterizedTest(name = "connector, JOB through {0}")
    @CsvSource({"gateway", "twilio", "vonage"})
    void theConnectorQueuesAtTheJobBoundOf112AndRefusesOneBelow(String config) {
        long before =
                engine(112).getRuntimeService().createProcessInstanceQuery().count();
        runRoundtrip(engine(112), config, "JOB");
        assertThat(engine(112).getRuntimeService().createProcessInstanceQuery().count())
                .as("limit = bound queues the send")
                .isEqualTo(before + 1);

        ProcessEngine below = engine(111);
        long belowBefore =
                below.getRuntimeService().createProcessInstanceQuery().count();
        assertThatThrownBy(() -> runRoundtrip(below, config, "JOB"))
                .hasStackTraceContaining("Refused connector 'sms-send' before the call")
                .hasStackTraceContaining("may hold a text of 112 characters")
                .hasStackTraceContaining("string-variable-limit is only 111");
        assertThat(below.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(WIREMOCK.getAllServeEvents())
                .as("JOB never calls the provider now")
                .isEmpty();
    }

    private static void gatewayAnswersWithAMessageIdOfOneOverTheBound() {
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"" + "i".repeat(256) + "\",\"status\":\"queued\"}")));
    }

    private static Map<String, Object> variables(ProcessEngine engine, String processInstanceId) {
        Map<String, Object> variables = new HashMap<>();
        engine.getRuntimeService()
                .createVariableInstanceQuery()
                .processInstanceIdIn(processInstanceId)
                .list()
                .forEach(v -> variables.put(v.getName(), v.getValue()));
        return variables;
    }

    /** Runs {@code action} and returns the WARN lines the logger of {@code source} wrote meanwhile. */
    private static List<String> warnings(Class<?> source, Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(source);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
            return appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN)
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    /**
     * ERR-9, delegate: the gateway accepted the message and its id is one character over the limit (the assumed
     * bound); without Spin that one variable is left unset and logged, the others are set, one request was made.
     */
    @Test
    void aConfirmedSendWhoseMessageIdCannotBeStoredLeavesThatVariableUnsetAndWarns() {
        gatewayAnswersWithAMessageIdOfOneOverTheBound();
        ProcessEngine edge = engine(255);

        String[] instance = new String[1];
        List<String> warnings = warnings(
                io.github.kthoms.operaton.connector.sms.delegate.SmsSendDelegate.class,
                () -> instance[0] = edge.getRuntimeService()
                        .startProcessInstanceByKey("sms-delegate", Map.of("to", TO))
                        .getId());

        assertThat(WIREMOCK.getAllServeEvents()).as("exactly one request").hasSize(1);
        assertThat(variables(edge, instance[0]))
                .as("the other results are set")
                .containsKeys("reminderReference", "reminderProvider", "reminderConfig", "reminderProviderStatus")
                .containsEntry("reminderProviderStatus", "queued")
                .as("the unstorable result is unset")
                .doesNotContainKey("reminderMessageId");
        assertThat(warnings)
                .singleElement()
                .satisfies(w -> assertThat(w)
                        .contains("'gateway'")
                        .contains("reminderMessageId")
                        .contains("256 characters")
                        .contains("i".repeat(200) + "...")
                        .doesNotContain("i".repeat(201)));
    }

    /** ERR-9, connector: the same answer; the response carries null for the one text, the mapping of the others works. */
    @Test
    void aConfirmedSendWhoseMessageIdExceedsTheLimitIsNullInTheConnectorResponseAndWarns() {
        gatewayAnswersWithAMessageIdOfOneOverTheBound();
        ProcessEngine edge = engine(255);

        String[] instance = new String[1];
        List<String> warnings = warnings(
                io.github.kthoms.operaton.connector.sms.connector.SmsSendConnector.class,
                () -> instance[0] = runRoundtrip(edge, "gateway", "IMMEDIATE"));

        assertThat(WIREMOCK.getAllServeEvents()).as("exactly one request").hasSize(1);
        assertThat(variables(edge, instance[0]))
                .containsKeys("smsReference", "sentProvider", "sentDeliveryMode")
                .containsEntry("sentMessageId", null);
        assertThat(warnings)
                .singleElement()
                .satisfies(w -> assertThat(w)
                        .contains("'gateway'")
                        .contains("256 characters")
                        .contains("'messageId'")
                        .doesNotContain("i".repeat(201)));
    }

    private static void runRoundtrip(ProcessEngine engine, String config) {
        runRoundtrip(engine, config, "IMMEDIATE");
    }

    private static String runRoundtrip(ProcessEngine engine, String config, String mode) {
        Map<String, Object> variables = new HashMap<>();
        for (String name : new String[] {"cfg", "to", "from", "text", "mode"}) {
            variables.put(name, null);
        }
        variables.put("cfg", config);
        variables.put("to", TO);
        variables.put("text", "Hi");
        variables.put("mode", mode);
        return engine.getRuntimeService()
                .startProcessInstanceByKey("sms-roundtrip", variables)
                .getId();
    }
}
