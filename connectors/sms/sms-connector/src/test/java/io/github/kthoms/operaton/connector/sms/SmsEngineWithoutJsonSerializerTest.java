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

import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.provider.TestSignatures;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": on an engine without the Spin JSON
 * serializer, a send whose result may exceed the string-variable-limit is refused before the provider is called,
 * because a failure to store the result after the provider accepted the message would make every job retry send it
 * again. A send that fits works; a delivery status with a text that cannot be stored is answered with 500 so that the
 * provider retries, and is not correlated.
 */
class SmsEngineWithoutJsonSerializerTest {

    private static final String TO = "+4915112345678";

    private static ProcessEngine tiny;
    private static ProcessEngine standard;
    private static SmsProviderRegistry standardRegistry;

    @BeforeAll
    static void startEngines() {
        SmsConnectorPlugin tinyPlugin = plugin(10);
        tiny = engine("sms-no-spin-tiny", tinyPlugin);
        SmsConnectorPlugin standardPlugin = plugin(2000);
        standard = engine("sms-no-spin-standard", standardPlugin);
        standardRegistry = standardPlugin.getRegistry();
    }

    private static SmsConnectorPlugin plugin(int limit) {
        SmsConnectorPlugin plugin = new SmsConnectorPlugin();
        plugin.setProviders(Map.of("gateway", TestProviders.gateway()));
        plugin.setDefaultConfig("gateway");
        plugin.setStringVariableLimit(limit);
        return plugin;
    }

    private static ProcessEngine engine(String name, SmsConnectorPlugin plugin) {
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
                .addClasspathResource("bpmn/sms-delegate.bpmn")
                .addClasspathResource("bpmn/sms-roundtrip.bpmn")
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
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"gw-1\",\"status\":\"queued\"}")));
    }

    private static ProcessInstance roundtrip(ProcessEngine engine) {
        Map<String, Object> variables = new HashMap<>();
        for (String name : new String[] {"cfg", "to", "from", "text", "mode"}) {
            variables.put(name, null);
        }
        variables.put("cfg", "gateway");
        variables.put("to", TO);
        variables.put("text", "Hi");
        return engine.getRuntimeService().startProcessInstanceByKey("sms-roundtrip", variables);
    }

    @Test
    void aSendThatMayNotFitTheLimitIsRefusedBeforeTheProviderIsCalled() {
        assertThatThrownBy(() -> tiny.getRuntimeService().startProcessInstanceByKey("sms-delegate", Map.of("to", TO)))
                .hasStackTraceContaining("Refused the SMS operation 'sms-send' before the call")
                .hasStackTraceContaining("string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                .hasStackTraceContaining("raise the string-variable-limit to at least 255");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        assertThat(tiny.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aSendWhoseResultFitsTheLimitWorksWithoutSpin() {
        ProcessInstance instance =
                standard.getRuntimeService().startProcessInstanceByKey("sms-delegate", Map.of("to", TO));

        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
        assertThat(standard.getRuntimeService().getVariable(instance.getId(), "reminderMessageId"))
                .isEqualTo("gw-1");
    }

    @Test
    void aReferenceThatDoesNotFitTheLimitRefusesTheSendBeforeTheProviderIsCalled() {
        // the reference is the correlation key and must be a String variable, with or without Spin
        assertThatThrownBy(() -> roundtrip(tiny))
                .hasStackTraceContaining("more than the string-variable-limit of 10")
                .hasStackTraceContaining("must be a String variable");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aStatusWithATextThatCannotBeStoredIsAnsweredWith500AndNotCorrelatedAndAShortOneIs() {
        ProcessInstance instance = roundtrip(standard);
        String reference = (String) standard.getRuntimeService().getVariable(instance.getId(), "smsReference");
        SmsCallbackHandler handler = new SmsCallbackHandler(standard, standardRegistry);

        SmsCallbackHandler.Response refused = handler.handle(callback(reference, "m".repeat(2001)));

        assertThat(refused.status()).isEqualTo(500);
        assertThat(refused.body()).contains("not_storable");
        assertThat(standard.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        // the provider's retry with a text that fits is correlated
        assertThat(handler.handle(callback(reference, "gw-1")).status()).isEqualTo(200);
        assertThat(standard.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    private static CallbackRequest callback(String reference, String messageId) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("reference", reference);
        fields.put("messageId", messageId);
        fields.put("status", "failed");
        String body = Json.write(fields);
        return new CallbackRequest(
                "gateway",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/json"),
                        "X-Sms-Signature",
                                List.of(TestSignatures.gateway(TestProviders.GATEWAY_CALLBACK_SECRET, body))),
                null,
                body);
    }
}
