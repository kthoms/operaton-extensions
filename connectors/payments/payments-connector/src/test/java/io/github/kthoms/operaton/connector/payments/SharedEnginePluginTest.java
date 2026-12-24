/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.payments.PaymentsTestSupport.WIREMOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.payments.inbound.PaymentsNotificationHandler;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;

/**
 * Engines that are built in code the way a shared engine (bpm-platform.xml) does: the plugin registered by class
 * name without properties, the configuration set in a subclass (DOC-14), a bad configuration stopping the start and a
 * plugin inside a composite plugin still found by the connectors.
 */
class SharedEnginePluginTest {

    /** What bpm-platform.xml registers by class name: a subclass that sets its own configuration, no properties. */
    public static final class SharedEnginePaymentsPlugin extends PaymentsPlugin {
        public SharedEnginePaymentsPlugin() {
            PaymentsConfig mollie = PaymentsTestSupport.mollie();
            setConnections(Map.of("mollie", mollie));
            setStringVariableLimit(1500);
        }
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(
                post(urlEqualTo("/v2/payments"))
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withBody(
                                                "{\"id\":\"tr_1\",\"status\":\"open\",\"_links\":{\"checkout\":{\"href\":\"https://www.mollie.com/c/1\"}}}")));
    }

    private static final String TASK = PaymentsTestSupport.delegateTask(
            "io.github.kthoms.operaton.connector.payments.delegate.CreateDelegate",
            List.of("reference", "amount", "currency", "returnUrl"),
            "");
    private static final Map<String, Object> ORDER = Map.of(
            "reference", "o-1", "amount", "5.00", "currency", "EUR", "returnUrl", PaymentsTestSupport.RETURN_URL);

    private static void runCreate(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addString("s.bpmn", PaymentsTestSupport.process("shared-create", TASK))
                .deploy();
        engine.getRuntimeService().startProcessInstanceByKey("shared-create", ORDER);
    }

    @Test
    void aPluginSubclassThatSetsItsConfigurationWorksRegisteredWithoutProperties() {
        SharedEnginePaymentsPlugin plugin = new SharedEnginePaymentsPlugin();
        ProcessEngine engine = PaymentsTestSupport.engine(plugin);
        try {
            runCreate(engine);

            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(1500);
            assertThat(plugin.getRegistry().connectionNames()).containsExactly("mollie");
            WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/payments")));
        } finally {
            engine.close();
        }
    }

    @Test
    void aPluginInsideACompositePluginIsFoundByTheConnectors() {
        CompositeProcessEnginePlugin composite = new CompositeProcessEnginePlugin(new SharedEnginePaymentsPlugin());
        ProcessEngine engine = PaymentsTestSupport.engine(composite);
        try {
            runCreate(engine);
            WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/payments")));
        } finally {
            engine.close();
        }
    }

    @Test
    void aMissingConfigurationAndAnInvalidOneStopTheEngineStart() {
        assertThatThrownBy(() -> PaymentsTestSupport.engine(new PaymentsPlugin()))
                .hasStackTraceContaining("PaymentsException");
        PaymentsConfig bad = PaymentsTestSupport.mollie();
        bad.setMaxRetries(11);
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(Map.of("mollie", bad));
        assertThatThrownBy(() -> PaymentsTestSupport.engine(plugin))
                .hasStackTraceContaining("max-retries must be between 0 and 10, was 11");
    }

    @Test
    void aStringVariableLimitOutsideTheBoundsStopsTheEngineStart() {
        for (int limit : new int[] {0, 4001}) {
            PaymentsPlugin plugin = new PaymentsPlugin();
            plugin.setConnections(PaymentsTestSupport.connections());
            plugin.setStringVariableLimit(limit);
            assertThatThrownBy(() -> PaymentsTestSupport.engine(plugin)).hasStackTraceContaining("between 1 and 4000");
        }
    }

    @Test
    void aLimitOnThePluginThatDiffersFromAReadyRegistryStopsTheEngineStart() {
        PaymentsPlugin plugin = new PaymentsPlugin(PaymentsTestSupport.registry());
        plugin.setStringVariableLimit(1500);
        assertThatThrownBy(() -> PaymentsTestSupport.engine(plugin))
                .hasStackTraceContaining("set the limit on the registry");
    }

    @Test
    void theNotificationHandlerExistsOnlyOnceTheEngineIsBuilt() {
        PaymentsPlugin plugin = PaymentsTestSupport.plugin();
        assertThat(plugin.notificationHandler()).isEmpty();
        ProcessEngine engine = PaymentsTestSupport.engine(plugin);
        try {
            assertThat(plugin.notificationHandler()).isPresent();
        } finally {
            engine.close();
        }
    }

    @Test
    void aSecondPaymentsPluginOnOneEngineStopsTheEngineStartNamingBoth() {
        PaymentsPlugin first = PaymentsTestSupport.plugin();
        PaymentsPlugin second = PaymentsTestSupport.plugin();

        assertThatThrownBy(() -> PaymentsTestSupport.engine(first, second))
                .hasStackTraceContaining("2 PaymentsPlugin instances")
                .hasStackTraceContaining("register one plugin with all connections");
        // also when the second one is hidden inside a composite plugin
        assertThatThrownBy(() -> PaymentsTestSupport.engine(
                        PaymentsTestSupport.plugin(), new CompositeProcessEnginePlugin(PaymentsTestSupport.plugin())))
                .hasStackTraceContaining("2 PaymentsPlugin instances");
    }

    @Test
    void aNotificationAfterTheEngineWasClosedFailsLoudlyWithTheEngineAndTheConnection() {
        PaymentsPlugin plugin = PaymentsTestSupport.plugin();
        ProcessEngine engine = PaymentsTestSupport.engine(plugin);
        PaymentsNotificationHandler handler = plugin.notificationHandler().orElseThrow();
        String name = engine.getName();
        byte[] body = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(handler.handle("adyen", Map.of(), body).status())
                .as("the open engine answers")
                .isEqualTo(400);

        engine.close();

        assertThatThrownBy(() -> handler.handle("adyen", Map.of(), body))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("process engine '" + name + "'")
                .hasMessageContaining("closed")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("adyen"));
    }

    @Test
    void aReadyRegistryTogetherWithConnectionsOrADefaultOnThePluginStopsTheEngineStart() {
        PaymentsPlugin withConnections = new PaymentsPlugin(PaymentsTestSupport.registry());
        withConnections.setConnections(PaymentsTestSupport.connections());
        assertThatThrownBy(() -> PaymentsTestSupport.engine(withConnections))
                .hasStackTraceContaining("ready registry and also setConnections or setDefaultConnection");

        PaymentsPlugin withDefault = new PaymentsPlugin(PaymentsTestSupport.registry());
        withDefault.setDefaultConnection("mollie");
        assertThatThrownBy(() -> PaymentsTestSupport.engine(withDefault))
                .hasStackTraceContaining("ready registry and also setConnections or setDefaultConnection");

        ProcessEngine engine = PaymentsTestSupport.engine(new PaymentsPlugin(PaymentsTestSupport.registry()));
        engine.close();
    }

    private static List<String> lockTimeWarns(Map<String, PaymentsConfig> connections) {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(PaymentsPlugin.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            PaymentsPlugin plugin = new PaymentsPlugin();
            plugin.setConnections(connections);
            ProcessEngine engine = PaymentsTestSupport.engine(plugin);
            engine.close();
            return appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .map(e -> e.getFormattedMessage())
                    .toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aConnectionWhoseOperationMayTakeLongerThanTheJobLockTimeLogsOneWarnNamingItAndOthersNone() {
        PaymentsConfig slow = PaymentsTestSupport.mollie();
        slow.setMaxOperationDuration(java.time.Duration.ofMinutes(10));
        PaymentsConfig fast = PaymentsTestSupport.adyen();
        fast.setMaxOperationDuration(java.time.Duration.ofMinutes(5));
        Map<String, PaymentsConfig> connections = new java.util.LinkedHashMap<>();
        connections.put("slow", slow);
        connections.put("fast", fast);

        List<String> warns = lockTimeWarns(connections);

        assertThat(warns)
                .singleElement()
                .satisfies(m -> assertThat(m)
                        .contains("Payments connection 'slow'")
                        .doesNotContain("fast")
                        .contains("job lock time"));
        assertThat(lockTimeWarns(Map.of("fast", fast)))
                .as("5 minutes is the lock time, not above it")
                .isEmpty();
    }
}
