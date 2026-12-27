/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the push plugin, whose providers point at
 * an in-JVM WireMock server standing in for FCM and APNs; see {@code operaton.cfg.xml}.
 */
abstract class AbstractPushEngineTest {

    static final String PORT_PROPERTY = "push.test.wiremock";
    static final String SEND = "/v1/projects/" + TestSupport.PROJECT + "/messages:send";
    static final WireMockServer WIREMOCK = TestSupport.wireMock();

    static {
        System.setProperty(PORT_PROPERTY, TestSupport.base(WIREMOCK));
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void resetStubs() {
        WIREMOCK.resetAll();
        EngineConfigs.SLEEPER.clear();
        WIREMOCK.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse().withStatus(200).withBody("{\"access_token\":\"ya29.t\",\"expires_in\":3600}")));
    }

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("push-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    /** Starts the process with the variables the test BPMN models read; {@code null} unless given. */
    static ProcessInstance start(String key, Object... keysAndValues) {
        Map<String, Object> variables = new HashMap<>();
        for (String name :
                new String[] {"cfg", "provider", "title", "body", "data", "tokens", "key", "prefix", "tok"}) {
            variables.put(name, null);
        }
        for (int i = 0; i < keysAndValues.length; i += 2) {
            variables.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    static Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    static MappingBuilder fcmSendTo(String token) {
        return post(urlEqualTo(SEND)).withRequestBody(matchingJsonPath("$.message[?(@.token == '" + token + "')]"));
    }

    static RequestPatternBuilder fcmRequestsTo(String token) {
        return postRequestedFor(urlEqualTo(SEND))
                .withRequestBody(matchingJsonPath("$.message[?(@.token == '" + token + "')]"));
    }

    static void fcmAccepts(String token) {
        WIREMOCK.stubFor(fcmSendTo(token)
                .willReturn(aResponse().withStatus(200).withBody("{\"name\":\"projects/p/messages/" + token + "\"}")));
    }

    static void fcmUnregistered(String token) {
        WIREMOCK.stubFor(fcmSendTo(token)
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"error\":{\"status\":\"NOT_FOUND\",\"details\":[{\"@type\":\"type.googleapis.com/"
                                + "google.firebase.fcm.v1.FcmError\",\"errorCode\":\"UNREGISTERED\"}]}}")));
    }
}
