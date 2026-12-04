/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.camel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.camel.CamelContext;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.SimpleRegistry;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * An embedded engine (H2) and a Camel context for a test class. The context finds the engine in its registry (the way
 * it does in Spring) and the {@code operaton-bpm} component through Camel's service discovery. The expression beans
 * {@code camel} and {@code camelSend} are registered in the engine.
 */
final class CamelEngine {

    final SimpleRegistry registry = new SimpleRegistry();
    final DefaultCamelContext camel = new DefaultCamelContext(registry);
    final CamelSender sender = new CamelSender(camel);
    /** A sender that may also send to {@code mock:} and, unlike the default, not to {@code seda:}. */
    final CamelSender mockSender = new CamelSender(camel, List.of("Direct", "mock"));

    final ProcessEngineExtension extension = ProcessEngineExtension.builder()
            .closeEngineAfterAllTests()
            .configurator(configuration -> configuration.setBeans(new java.util.HashMap<>(Map.of(
                    "camel", new CamelServiceImpl(sender),
                    "camelSend", new CamelSendDelegate(sender),
                    "camelSendMock", new CamelSendDelegate(mockSender)))))
            .build();

    private final List<String> deployments = new ArrayList<>();
    private boolean started;

    ProcessEngine engine() {
        return extension.getProcessEngine();
    }

    /** Starts the context with the routes on first use. */
    void start(RouteBuilder routes) throws Exception {
        if (!started) {
            registry.bind("processEngine", engine());
            camel.addRoutes(routes);
            camel.start();
            started = true;
        }
    }

    CamelContext context() {
        return camel;
    }

    MockEndpoint mock(String uri) {
        return camel.getEndpoint(uri, MockEndpoint.class);
    }

    /** Deploys the BPMN process {@code id} with the given elements between the process tags; returns the deployment id. */
    String deploy(String id, String elements) {
        return deploy(id, "", elements);
    }

    /** As {@link #deploy(String, String)} with elements (messages, signals, errors) next to the process. */
    String deploy(String id, String definitions, String elements) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/test">
                %s
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                %s
                  </process>
                </definitions>
                """.formatted(definitions, id, elements);
        String deploymentId = engine().getRepositoryService()
                .createDeployment()
                .addString(id + ".bpmn", xml)
                .deploy()
                .getId();
        deployments.add(deploymentId);
        return deploymentId;
    }

    /** Removes what the test deployed and resets the mock endpoints. */
    void cleanUp() {
        MockEndpoint.resetMocks(camel);
        for (String deployment : deployments) {
            engine().getRepositoryService().deleteDeployment(deployment, true);
        }
        deployments.clear();
    }

    void stop() throws Exception {
        sender.close();
        mockSender.close();
        camel.stop();
    }
}
