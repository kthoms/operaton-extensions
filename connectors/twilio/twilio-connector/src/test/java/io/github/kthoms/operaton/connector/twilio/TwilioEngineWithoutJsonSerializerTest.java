/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * The class "a remote side effect first, the conversion of the result after it": on an engine without the Spin JSON
 * serializer, a write whose result may exceed the string-variable-limit is refused before any request, because a
 * failure to store the result after Twilio acted would make every job retry send the message again. A write that
 * fits, and every read, still works.
 */
class TwilioEngineWithoutJsonSerializerTest {

    private static ProcessEngine tiny;
    private static ProcessEngine standard;

    @BeforeAll
    static void startEngines() {
        tiny = engine("twilio-no-spin-tiny", 10);
        standard = engine("twilio-no-spin-standard", 2000);
    }

    private static ProcessEngine engine(String name, int limit) {
        TwilioConnectorPlugin plugin = new TwilioConnectorPlugin();
        plugin.setDefaultAccount("main");
        plugin.setStringVariableLimit(limit);
        plugin.setAccounts(Map.of("main", TwilioStub.main()));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        ProcessEngine built = configuration.buildProcessEngine();
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/twilio-send-delegate-wait.bpmn")
                .addClasspathResource("bpmn/twilio-send-delegate-omit.bpmn")
                .addClasspathResource("bpmn/twilio-fetch-delegate-wait.bpmn")
                .addClasspathResource("bpmn/twilio-verify-start-delegate-wait.bpmn")
                .addClasspathResource("bpmn/twilio-verify-check-delegate-wait.bpmn")
                .deploy();
        return built;
    }

    @AfterAll
    static void stop() {
        tiny.close();
        standard.close();
    }

    @BeforeEach
    void reset() {
        TwilioStub.reset();
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse().withStatus(201).withBody(TwilioStub.verificationJson("pending", "sms"))));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson("approved", "sms"))));
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse().withBody(TwilioStub.messageJson("delivered", TwilioStub.TO, TwilioStub.FROM))));
    }

    private static void send(ProcessEngine engine) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-send-delegate-wait", Map.of("account", "main", "phone", TwilioStub.TO));
    }

    private static void fetch(ProcessEngine engine) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-fetch-delegate-wait", Map.of("account", "main", "sid", TwilioStub.MESSAGE_SID));
    }

    @Test
    void aWriteThatMayNotFitTheLimitIsRefusedBeforeTheCallWithAnExplanation() {
        assertThatThrownBy(() -> send(tiny))
                .hasStackTraceContaining("Refused the Twilio operation 'twilio-send-message' before the call")
                .hasStackTraceContaining("string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                .hasStackTraceContaining("raise the string-variable-limit to at least 512");
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
        assertThat(tiny.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    /** The verification operations change something at Twilio too: refused before the call like a send. */
    @ParameterizedTest
    @ValueSource(strings = {"twilio-verify-start-delegate-wait", "twilio-verify-check-delegate-wait"})
    void aVerificationStartAndACodeCheckAreRefusedBeforeTheCallWithoutSpin(String process) {
        String operation = process.contains("start") ? "twilio-verify-start" : "twilio-verify-check";

        assertThatThrownBy(() -> tiny.getRuntimeService()
                        .startProcessInstanceByKey(process, Map.of("account", "main", "phone", TwilioStub.TO)))
                .hasStackTraceContaining("Refused the Twilio operation '" + operation + "' before the call")
                .hasStackTraceContaining("string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
        assertRolledBack(tiny);

        // at the bound of the results these operations can store (an email address, 254) the same operation runs
        ProcessEngine atBound = engine("twilio-no-spin-verify-" + process.hashCode(), 254);
        try {
            atBound.getRuntimeService()
                    .startProcessInstanceByKey(process, Map.of("account", "main", "phone", TwilioStub.TO));
            assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
        } finally {
            atBound.close();
        }
    }

    /**
     * ERR-9: Twilio confirmed the send, and its errorMessage is one character over the limit (the assumed bound);
     * without Spin that one variable is left unset and logged, every other variable is set, one request was made.
     */
    @Test
    void aConfirmedSendWhoseErrorMessageCannotBeStoredCompletesWithThatVariableUnsetAndAWarning() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM)
                                .replace("\"error_message\":null", "\"error_message\":\"" + "e".repeat(513) + "\""))));
        ProcessEngine edge = engine("twilio-no-spin-err9", 512);
        Logger logger = (Logger)
                LoggerFactory.getLogger("io.github.kthoms.operaton.connector.twilio.delegate.AbstractTwilioDelegate");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            edge.getRuntimeService()
                    .startProcessInstanceByKey(
                            "twilio-send-delegate-wait", Map.of("account", "main", "phone", TwilioStub.TO));

            assertThat(TwilioStub.SERVER.getAllServeEvents())
                    .as("exactly one request")
                    .hasSize(1);
            Map<String, Object> variables = new java.util.HashMap<>();
            edge.getRuntimeService()
                    .createVariableInstanceQuery()
                    .list()
                    .forEach(v -> variables.put(v.getName(), v.getValue()));
            assertThat(variables)
                    .as("the other results are set")
                    .containsEntry("twilioMessageSid", TwilioStub.MESSAGE_SID)
                    .containsEntry("twilioStatus", "queued");
            assertThat(variables).as("the unstorable result is unset").doesNotContainKey("twilioErrorMessage");
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == Level.WARN)
                    .singleElement()
                    .satisfies(e -> assertThat(e.getFormattedMessage())
                            .contains("twilio-send-message")
                            .contains("'main'")
                            .contains(TwilioStub.MESSAGE_SID)
                            .contains("twilioErrorMessage")
                            .contains("513 characters")
                            .doesNotContain("eeeee"));
        } finally {
            logger.detachAppender(appender);
            edge.close();
        }
    }

    /**
     * CFG-9: the only long text is errorMessage; a call that omits it stores nothing that may exceed the limit, so
     * the refusal before the call does not apply (limit 40 holds a SID and a date, not the assumed 512 characters).
     */
    @Test
    void aSendThatOmitsTheErrorMessageIsNotRefusedBeforeTheCallWithoutSpin() {
        ProcessEngine small = engine("twilio-no-spin-omit", 40);
        try {
            assertThatThrownBy(() -> small.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "twilio-send-delegate-wait", Map.of("account", "main", "phone", TwilioStub.TO)))
                    .hasStackTraceContaining("Refused the Twilio operation 'twilio-send-message' before the call");
            assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();

            var instance = small.getRuntimeService()
                    .startProcessInstanceByKey(
                            "twilio-send-delegate-omit", Map.of("account", "main", "phone", TwilioStub.TO));

            assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
            assertThat(small.getRuntimeService().getVariable(instance.getId(), "twilioMessageSid"))
                    .isEqualTo(TwilioStub.MESSAGE_SID);
            assertThat(small.getRuntimeService().getVariable(instance.getId(), "twilioErrorMessage"))
                    .isNull();
        } finally {
            small.close();
        }
    }

    @Test
    void aWriteWhoseResultFitsTheLimitWorksWithoutSpin() {
        send(standard);

        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aReadIsNotRefusedAndALongResultFailsAfterTheReadOnly() {
        fetch(standard);
        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);

        // a read changes nothing at Twilio, so a failure to store it is harmless to repeat
        assertThatThrownBy(() -> fetch(tiny))
                .hasStackTraceContaining("engine has no serializer for the data format application/json");
        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(2);
        assertRolledBack(tiny);
    }

    /** The failed store committed nothing: no instance, no variable, no history of either. */
    private static void assertRolledBack(ProcessEngine engine) {
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("no process instance")
                .isZero();
        assertThat(engine.getRuntimeService().createVariableInstanceQuery().count())
                .as("no result variable committed")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .as("no history")
                .isZero();
    }

    /** The edge of the assumed errorMessage bound (512): limit = bound sends, limit = bound - 1 is refused. */
    @ParameterizedTest
    @ValueSource(ints = {512, 511})
    void aWriteRunsAtTheBoundAndIsRefusedWithoutAnyRequestOneBelow(int limit) {
        ProcessEngine edge = engine("twilio-no-spin-edge-" + limit, limit);
        try {
            if (limit >= 512) {
                send(edge);
                assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
            } else {
                assertThatThrownBy(() -> send(edge))
                        .hasStackTraceContaining("Refused the Twilio operation 'twilio-send-message' before the call")
                        .hasStackTraceContaining("raise the string-variable-limit to at least 512");
                assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
                assertRolledBack(edge);
            }
        } finally {
            edge.close();
        }
    }

    /**
     * CFG-9: the bound is per operation. A verification stores no errorMessage, so its bound is the 254 characters of
     * an email address, not 512: it runs at limit 300 without Spin, and is refused at 253 with no request.
     */
    @ParameterizedTest
    @ValueSource(strings = {"twilio-verify-start-delegate-wait", "twilio-verify-check-delegate-wait"})
    void aVerificationUsesItsOwnBoundNotTheMessageBound(String process) {
        ProcessEngine above = engine("twilio-no-spin-v300-" + process.hashCode(), 300);
        ProcessEngine below = engine("twilio-no-spin-v253-" + process.hashCode(), 253);
        try {
            above.getRuntimeService()
                    .startProcessInstanceByKey(process, Map.of("account", "main", "phone", TwilioStub.TO));
            assertThat(TwilioStub.SERVER.getAllServeEvents())
                    .as("call made at 300")
                    .hasSize(1);

            TwilioStub.SERVER.resetRequests();
            assertThatThrownBy(() -> below.getRuntimeService()
                            .startProcessInstanceByKey(process, Map.of("account", "main", "phone", TwilioStub.TO)))
                    .hasStackTraceContaining("before the call")
                    .hasStackTraceContaining("string-variable-limit is only 253")
                    .hasStackTraceContaining("may hold a text of 254 characters");
            assertThat(TwilioStub.SERVER.getAllServeEvents())
                    .as("no request at 253")
                    .isEmpty();
        } finally {
            above.close();
            below.close();
        }
    }

    /**
     * CFG-9: omitResults=errorMessage no longer disables the refusal: the message SID (34 characters) still has to
     * fit the limit without Spin. Limit 33 is refused with no request, 34 sends.
     */
    @ParameterizedTest
    @ValueSource(ints = {34, 33})
    void aSendThatOmitsTheErrorMessageStillNeedsTheSidToFit(int limit) {
        ProcessEngine edge = engine("twilio-no-spin-omit-edge-" + limit, limit);
        try {
            Map<String, Object> variables = Map.of("account", "main", "phone", TwilioStub.TO);
            if (limit >= 34) {
                edge.getRuntimeService().startProcessInstanceByKey("twilio-send-delegate-omit", variables);
                assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
            } else {
                assertThatThrownBy(() -> edge.getRuntimeService()
                                .startProcessInstanceByKey("twilio-send-delegate-omit", variables))
                        .hasStackTraceContaining("Refused the Twilio operation 'twilio-send-message' before the call")
                        .hasStackTraceContaining("string-variable-limit is only 33")
                        .hasStackTraceContaining("may hold a text of 34 characters");
                assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
                assertRolledBack(edge);
            }
        } finally {
            edge.close();
        }
    }

    /**
     * ERR-9: after Twilio confirmed a send, a result that is an object or a list (status, price) is logged at WARN
     * and left unset; the others are set and exactly one request was made.
     */
    @Test
    void aConfirmedSendWithANonScalarResultCompletesWithThatVariableUnsetAndAWarning() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM)
                                .replace("\"status\":\"queued\"", "\"status\":{\"nested\":\"object-secret\"}")
                                .replace("\"price\":null", "\"price\":[\"list-secret\"]"))));
        Logger logger = (Logger)
                LoggerFactory.getLogger("io.github.kthoms.operaton.connector.twilio.delegate.AbstractTwilioDelegate");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            send(standard);

            assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
            Map<String, Object> variables = new java.util.HashMap<>();
            standard.getRuntimeService()
                    .createVariableInstanceQuery()
                    .list()
                    .forEach(v -> variables.put(v.getName(), v.getValue()));
            assertThat(variables)
                    .containsEntry("twilioMessageSid", TwilioStub.MESSAGE_SID)
                    .doesNotContainKeys("twilioStatus", "twilioPrice");
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == Level.WARN)
                    .hasSize(2)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage())
                            .contains("twilio-send-message")
                            .contains(TwilioStub.MESSAGE_SID)
                            .doesNotContain("secret"))
                    .anySatisfy(e -> assertThat(e.getFormattedMessage()).contains("'status'"))
                    .anySatisfy(e -> assertThat(e.getFormattedMessage()).contains("'price'"));
        } finally {
            logger.detachAppender(appender);
            standard.getRuntimeService()
                    .createProcessInstanceQuery()
                    .list()
                    .forEach(i -> standard.getRuntimeService().deleteProcessInstance(i.getId(), "cleanup"));
        }
    }

    /** ERR-9 for the verification start: an object in {@code channel} after the code was sent leaves it unset. */
    @Test
    void aConfirmedVerificationStartWithANonScalarResultCompletesWithThatVariableUnset() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.verificationJson("pending", "sms")
                                .replace("\"channel\":\"sms\"", "\"channel\":{\"x\":1}"))));

        standard.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-verify-start-delegate-wait", Map.of("account", "main", "phone", TwilioStub.TO));

        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
        Map<String, Object> variables = new java.util.HashMap<>();
        standard.getRuntimeService()
                .createVariableInstanceQuery()
                .list()
                .forEach(v -> variables.put(v.getName(), v.getValue()));
        assertThat(variables).containsKey("twilioVerificationSid").doesNotContainKey("twilioChannel");
    }
}
