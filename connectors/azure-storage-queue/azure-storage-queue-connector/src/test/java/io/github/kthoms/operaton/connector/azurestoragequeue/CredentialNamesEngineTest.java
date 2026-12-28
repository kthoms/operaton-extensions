/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A task of the send and the receive delegate that carries a local variable named like a credential or an endpoint
 * (any case, any of the spellings of the setting) is refused, and the value never reaches the failure.
 */
class CredentialNamesEngineTest {

    static final AzureStorageQueueConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    static Stream<Arguments> refusedNames() {
        Stream.Builder<Arguments> arguments = Stream.builder();
        for (String delegate : new String[] {"azureStorageQueueSend", "azureStorageQueueReceive"}) {
            for (String name : new String[] {
                "password",
                "URL",
                "Url",
                "client-id",
                "client_id",
                "clientId",
                "tenant-id",
                "tenant_id",
                "authority-host",
                "authorityhost",
                "authority_host",
                "accountKey",
                "SAS-Token"
            }) {
                arguments.add(Arguments.of(delegate, name));
            }
        }
        return arguments.build();
    }

    @ParameterizedTest(name = "{0} refuses the local variable {1}")
    @MethodSource("refusedNames")
    void aLocalVariableNamedLikeACredentialIsRefused(String delegate, String name) {
        String queue = AzuriteSupport.newQueue();
        String process = "refuse-" + Math.abs((delegate + name).hashCode());
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/test">
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="step"/>
                    <serviceTask id="step" operaton:delegateExpression="${%s}">
                      <extensionElements>
                        <operaton:inputOutput>
                          <operaton:inputParameter name="queue">%s</operaton:inputParameter>
                          <operaton:inputParameter name="message">x</operaton:inputParameter>
                          <operaton:inputParameter name="%s">CRED-VALUE</operaton:inputParameter>
                        </operaton:inputOutput>
                      </extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f2" sourceRef="step" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(process, delegate, queue, name);
        String deployment = engine.getRepositoryService()
                .createDeployment()
                .addString(process + ".bpmn", xml)
                .deploy()
                .getId();
        try {
            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey(process))
                    .satisfies(e -> {
                        StringBuilder chain = new StringBuilder();
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            chain.append(t.getMessage()).append('\n');
                        }
                        assertThat(chain.toString()).contains("'" + name + "' is refused");
                        assertThat(chain.toString()).doesNotContain("CRED-VALUE");
                    });
            // nothing was sent or received
            assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                            .count())
                    .isZero();
        } finally {
            engine.getRepositoryService().deleteDeployment(deployment, true);
        }
    }
}
