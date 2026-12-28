/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * Shared fixtures: one in-JVM WireMock server (random port, bound to the loopback address) that stands in for all three
 * hosted provider APIs (their paths do not overlap), throwaway credentials and engines built in code.
 */
final class PaymentsTestSupport {

    static final String ADYEN_KEY = "throwaway-adyen-api-key";
    static final String ADYEN_HMAC = "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF";
    static final String MOLLIE_KEY = "test_throwawaymolliekey0123456789";
    static final String PAYPAL_ID = "throwaway-paypal-client-id";
    static final String PAYPAL_SECRET = "throwaway-paypal-client-secret";
    static final String PAYPAL_WEBHOOK = "WH-THROWAWAY-1";
    static final String RETURN_URL = "https://shop.example.com/checkout/done";

    static final WireMockServer WIREMOCK;
    private static final AtomicInteger COUNTER = new AtomicInteger();

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"));
        WIREMOCK.start();
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    private PaymentsTestSupport() {}

    static String base() {
        return "http://127.0.0.1:" + WIREMOCK.port();
    }

    private static PaymentsConfig common(PaymentsConfig config) {
        config.setTestBaseUrl(base());
        config.setAllowedReturnUrls(List.of("https://shop.example.com/checkout"));
        config.setMaxRetries(1);
        config.setRetryDelay(Duration.ofMillis(10));
        config.setRequestTimeout(Duration.ofSeconds(5));
        return config;
    }

    static PaymentsConfig adyen() {
        PaymentsConfig config = new PaymentsConfig();
        config.setProvider(PaymentsConfig.Provider.ADYEN);
        config.setApiKey(ADYEN_KEY);
        config.setMerchantAccount("ShopECOM");
        config.setHmacKey(ADYEN_HMAC);
        return common(config);
    }

    static PaymentsConfig mollie() {
        PaymentsConfig config = new PaymentsConfig();
        config.setProvider(PaymentsConfig.Provider.MOLLIE);
        config.setApiKey(MOLLIE_KEY);
        config.setNotificationUrl("https://shop.example.com/operaton-payments/notifications/mollie");
        return common(config);
    }

    static PaymentsConfig paypal() {
        PaymentsConfig config = new PaymentsConfig();
        config.setProvider(PaymentsConfig.Provider.PAYPAL);
        config.setClientId(PAYPAL_ID);
        config.setClientSecret(PAYPAL_SECRET);
        config.setWebhookId(PAYPAL_WEBHOOK);
        return common(config);
    }

    /** The three connections by the names {@code adyen}, {@code mollie} and {@code paypal}. */
    static Map<String, PaymentsConfig> connections() {
        Map<String, PaymentsConfig> map = new LinkedHashMap<>();
        map.put("adyen", adyen());
        map.put("mollie", mollie());
        map.put("paypal", paypal());
        return map;
    }

    static PaymentsRegistry registry() {
        return new PaymentsRegistry(connections(), null, 2000, duration -> {}, Clock.systemUTC());
    }

    static PaymentsPlugin plugin() {
        PaymentsPlugin plugin = new PaymentsPlugin();
        plugin.setConnections(connections());
        return plugin;
    }

    /** An engine with H2 in memory, the Connect plugin and the given plugins. */
    static ProcessEngine engine(ProcessEnginePlugin... plugins) {
        String name = "payments-test-" + COUNTER.incrementAndGet();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> list = new ArrayList<>();
        list.add(new ConnectProcessEnginePlugin());
        list.addAll(List.of(plugins));
        configuration.setProcessEnginePlugins(list);
        return configuration.buildProcessEngine();
    }

    /** An engine with the Connect and the Spin plugin (JSON object values for long texts) and the given plugins. */
    static ProcessEngine engineWithSpin(ProcessEnginePlugin... plugins) {
        ProcessEnginePlugin[] all = new ProcessEnginePlugin[plugins.length + 1];
        all[0] = new SpinProcessEnginePlugin();
        System.arraycopy(plugins, 0, all, 1, plugins.length);
        return engine(all);
    }

    /** A process with one service task between start and end. */
    static String process(String id, String task) {
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="payments-test">
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="task"/>
                    %s
                    <sequenceFlow id="f2" sourceRef="task" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(id, task);
    }

    /** A connector service task; every input is the process variable of the same name. */
    static String connectorTask(String connectorId, List<String> inputs, List<String> outputs) {
        StringBuilder xml = new StringBuilder(
                "<serviceTask id=\"task\"><extensionElements><operaton:connector><operaton:inputOutput>");
        inputs.forEach(n -> xml.append("<operaton:inputParameter name=\"")
                .append(n)
                .append("\">${")
                .append(n)
                .append("}</operaton:inputParameter>"));
        outputs.forEach(n -> xml.append("<operaton:outputParameter name=\"")
                .append(n)
                .append("\">${")
                .append(n)
                .append("}</operaton:outputParameter>"));
        return xml.append("</operaton:inputOutput><operaton:connectorId>")
                .append(connectorId)
                .append("</operaton:connectorId></operaton:connector></extensionElements></serviceTask>")
                .toString();
    }

    /** A delegate service task by class name; every input is the process variable of the same name, asynchronous before. */
    static String delegateTask(String delegateClass, List<String> inputs, String extraAttributes) {
        StringBuilder xml = new StringBuilder("<serviceTask id=\"task\" operaton:class=\"" + delegateClass + "\" "
                + extraAttributes + "><extensionElements><operaton:inputOutput>");
        inputs.forEach(n -> xml.append("<operaton:inputParameter name=\"")
                .append(n)
                .append("\">${")
                .append(n)
                .append("}</operaton:inputParameter>"));
        return xml.append("</operaton:inputOutput></extensionElements></serviceTask>")
                .toString();
    }
}
