/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.HashMap;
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
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.VariableInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * The class "a remote side effect first, the conversion of the result after it": on an engine without the Spin JSON
 * serializer, a write whose result may exceed the string-variable-limit is refused before any request, because a
 * failure to store the result after Stripe carried the call out would make every job retry repeat it. A write that
 * fits, and every read, still works.
 */
class StripeEngineWithoutJsonSerializerTest {

    private static final WireMockServer WIREMOCK = StripeStubs.WIREMOCK;
    private static ProcessEngine tiny;
    private static ProcessEngine standard;

    @BeforeAll
    static void startEngines() {
        tiny = engine("stripe-no-spin-tiny", 10);
        standard = engine("stripe-no-spin-standard", 2000);
    }

    private static ProcessEngine engine(String name, int limit) {
        StripeConnectorPlugin plugin = new StripeConnectorPlugin();
        plugin.setDefaultAccount("wm");
        plugin.setStringVariableLimit(limit);
        plugin.setAccounts(Map.of("wm", TestAccounts.wiremock()));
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
                .addClasspathResource("bpmn/payment-intent-delegate.bpmn")
                .addClasspathResource("bpmn/customer-retrieve-delegate.bpmn")
                .addClasspathResource("bpmn/checkout-session-delegate.bpmn")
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
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withBody("{\"id\":\"pi_1\",\"object\":\"payment_intent\",\"status\":\"ok\"}")));
        WIREMOCK.stubFor(get("/v1/customers/cus_42")
                .willReturn(aResponse().withBody("{\"id\":\"cus_42\",\"description\":\"a customer record\"}")));
    }

    private static void pay(ProcessEngine engine, boolean includeJson) {
        pay(engine, includeJson, false, "Order 1");
    }

    private static void pay(ProcessEngine engine, boolean includeJson, boolean includeSecret, String description) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("account", "wm");
        variables.put("amount", 1500);
        variables.put("currency", "eur");
        variables.put("description", description);
        variables.put("includeSecret", includeSecret);
        variables.put("includeJson", includeJson);
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("payment-intent-delegate", variables);
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());
    }

    private static void retrieve(ProcessEngine engine) {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("customer-retrieve-delegate", Map.of("account", "wm"));
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());
    }

    private static void checkout(ProcessEngine engine) {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("checkout-session-delegate", Map.of("account", "wm"));
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());
    }

    /** The failed store committed nothing: no result variable, no instance at the end of the call. */
    private static void assertNoResultCommitted(ProcessEngine engine) {
        assertThat(engine.getRuntimeService().createVariableInstanceQuery().list())
                .as("no result variable (prefix pi, cu or cs) committed")
                .extracting(VariableInstance::getName)
                .noneMatch(name -> name.matches("(pi|cu|cs)[A-Z].*"));
    }

    @Test
    void aWriteThatMayNotFitTheLimitIsRefusedBeforeTheCallWithAnExplanation() {
        assertThatThrownBy(() -> pay(tiny, false))
                .hasStackTraceContaining("Refused the Stripe operation 'stripe-payment-intent-create' before the call")
                .hasStackTraceContaining("string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                .hasStackTraceContaining("raise the string-variable-limit to at least 255");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void theWholeAnswerOfAWriteHasNoKnownLengthSoItIsRefusedBeforeTheCallAtAnyLimit() {
        assertThatThrownBy(() -> pay(standard, true))
                .hasStackTraceContaining("Refused the Stripe operation 'stripe-payment-intent-create' before the call")
                .hasStackTraceContaining("the whole answer (includeResponseJson)")
                .hasStackTraceContaining("operaton-engine-plugin-spin");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aWriteWhoseResultFitsTheLimitWorksWithoutSpin() {
        pay(standard, false);

        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aReadIsNotRefusedAndALongResultFailsAfterTheReadOnly() {
        retrieve(standard);
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);

        // a read changes nothing at Stripe, so a failure to store it is harmless to repeat
        assertThatThrownBy(() -> retrieve(tiny))
                .hasStackTraceContaining("engine has no serializer for the data format application/json");
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(2);
        assertNoResultCommitted(tiny);
        // rolled back: the instance did not move on to the wait state
        assertThat(tiny.getRuntimeService()
                        .createExecutionQuery()
                        .activityId("wait")
                        .count())
                .as("the instance did not reach the wait state")
                .isZero();
    }

    /** The edge of each assumed bound: limit = bound sends, limit = bound - 1 is refused with no request. */
    @ParameterizedTest
    @ValueSource(ints = {255, 254})
    void aPaymentIntentRunsAtTheIdBoundAndIsRefusedWithoutAnyRequestOneBelow(int limit) {
        ProcessEngine edge = engine("stripe-no-spin-pi-" + limit, limit);
        try {
            if (limit >= 255) {
                pay(edge, false);
                assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
            } else {
                assertThatThrownBy(() -> pay(edge, false))
                        .hasStackTraceContaining("raise the string-variable-limit to at least 255");
                assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
                assertNoResultCommitted(edge);
            }
        } finally {
            edge.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1024, 1023})
    void aCheckoutSessionRunsAtTheUrlBoundAndIsRefusedWithoutAnyRequestOneBelow(int limit) {
        WIREMOCK.stubFor(post("/v1/checkout/sessions")
                .willReturn(aResponse().withBody("{\"id\":\"cs_1\",\"url\":\"https://checkout.stripe.com/c/x\"}")));
        ProcessEngine edge = engine("stripe-no-spin-cs-" + limit, limit);
        try {
            if (limit >= 1024) {
                checkout(edge);
                assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
            } else {
                assertThatThrownBy(() -> checkout(edge))
                        .hasStackTraceContaining("raise the string-variable-limit to at least 1024");
                assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
            }
        } finally {
            edge.close();
        }
    }

    /** The edge of the client_secret bound: limit = 512 sends, 511 is refused with no request. */
    @ParameterizedTest
    @ValueSource(ints = {512, 511})
    void aClientSecretRunsAtItsBoundAndIsRefusedWithoutAnyRequestOneBelow(int limit) {
        ProcessEngine edge = engine("stripe-no-spin-secret-" + limit, limit);
        try {
            if (limit >= 512) {
                pay(edge, false, true, "Order 1");
                assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
            } else {
                assertThatThrownBy(() -> pay(edge, false, true, "Order 1"))
                        .hasStackTraceContaining("raise the string-variable-limit to at least 512");
                assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
                assertNoResultCommitted(edge);
            }
        } finally {
            edge.close();
        }
    }

    @Test
    void aTextParameterLongerThanTheLimitIsRefusedBeforeTheCallWithoutSpin() {
        ProcessEngine edge = engine("stripe-no-spin-param", 300);
        try {
            assertThatThrownBy(() -> pay(edge, false, false, "d".repeat(301)))
                    .hasStackTraceContaining(
                            "Refused the Stripe operation 'stripe-payment-intent-create' before the call")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 301");
            assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
            assertNoResultCommitted(edge);
        } finally {
            edge.close();
        }
    }

    /**
     * ERR-9: the limit is at the assumed bound (255), Stripe confirms the write and answers one character more
     * than that in one field. The step completes, that variable is absent, the others are set, there was exactly one
     * request, and a WARN names the operation and the Stripe object, not the value.
     */
    @Test
    void aConfirmedWriteWhoseAnswerHasAnUnstorableTextLeavesOnlyThatVariableUnsetAndWarns() {
        String tooLong = "e".repeat(256);
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse()
                        .withBody("{\"id\":\"pi_9\",\"object\":\"payment_intent\",\"status\":\"ok\","
                                + "\"description\":\"" + tooLong + "\"}")));
        ProcessEngine edge = engine("stripe-no-spin-err9", 255);
        Logger logger = (Logger) LoggerFactory.getLogger(AbstractStripeDelegateLogHolder.NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            pay(edge, false);

            assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
            // the process ends after the task, so the variables are read from the history
            assertThat(edge.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .list())
                    .extracting(org.operaton.bpm.engine.history.HistoricVariableInstance::getName)
                    .contains("piId", "piStatus", "piObject")
                    .doesNotContain("piDescription");
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("stripe-payment-intent-create")
                            .contains("payment_intent")
                            .contains("pi_9")
                            .contains("piDescription")
                            .doesNotContain(tooLong));
        } finally {
            logger.detachAppender(appender);
            edge.close();
        }
    }

    private static final class AbstractStripeDelegateLogHolder {
        static final String NAME = "io.github.kthoms.operaton.connector.stripe.delegate.AbstractStripeDelegate";
    }
}
