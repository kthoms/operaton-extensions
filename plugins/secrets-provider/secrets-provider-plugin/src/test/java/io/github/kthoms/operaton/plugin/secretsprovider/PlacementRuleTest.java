/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** A model that calls secret() where the engine stores the result outside the variable store is not deployed. */
class PlacementRuleTest {

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(new SecretsProviderPlugin()))
            .closeEngineAfterEachTest()
            .build();

    private static String model(String body) {
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/secrets-provider/test">
                  <message id="m1" name="order-paid"/>
                  <process id="placement" isExecutable="true" operaton:historyTimeToLive="P1D">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="step"/>
                    %s
                    <sequenceFlow id="f2" sourceRef="step" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(body);
    }

    private Throwable deploy(String body) {
        return catchThrowable(() -> engine.getRepositoryService()
                .createDeployment()
                .name("placement")
                .addString("placement.bpmn", model(body))
                .deploy());
    }

    static Stream<Arguments> refusedPlaces() {
        return Stream.of(
                Arguments.of("<userTask id='step' name=\"${secret('crm/api-token')}\"/>", "'name'"),
                Arguments.of("<userTask id='step' operaton:assignee=\"${secret('crm/api-token')}\"/>", "'assignee'"),
                Arguments.of(
                        "<userTask id='step' operaton:candidateUsers=\"#{ secret ('crm/api-token')}\"/>",
                        "'candidateUsers'"),
                // a string literal with a closing brace before the call
                Arguments.of("<userTask id='step' name=\"${'}' != '' ? secret('crm/api-token') : ''}\"/>", "'name'"),
                // side effects through methods in allowed-looking places
                Arguments.of(
                        "<userTask id='step'><extensionElements><operaton:taskListener event='create'"
                                + " expression=\"${task.setName(secret('crm/api-token'))}\"/></extensionElements>"
                                + "</userTask>",
                        "'expression'"),
                Arguments.of(
                        "<serviceTask id='step'"
                                + " operaton:expression=\"${execution.setProcessBusinessKey(secret('a/b'))}\"/>",
                        "'expression'"),
                Arguments.of(
                        "<userTask id='step'><extensionElements><operaton:formProperty id='p'"
                                + " expression=\"${secret('crm/api-token')}\"/></extensionElements></userTask>",
                        "'expression'"),
                Arguments.of(
                        "<serviceTask id='step' operaton:expression='${true}'><extensionElements><operaton:inputOutput>"
                                + "<operaton:outputParameter name='copy'>${secret('crm/api-token')}"
                                + "</operaton:outputParameter></operaton:inputOutput></extensionElements></serviceTask>",
                        "<outputParameter>"),
                Arguments.of(
                        "<serviceTask id='step' operaton:expression='${true}'><extensionElements><operaton:inputOutput>"
                                + "<operaton:inputParameter name='t'><operaton:script scriptFormat='juel'>"
                                + "${secret('crm/api-token')}</operaton:script></operaton:inputParameter>"
                                + "</operaton:inputOutput></extensionElements></serviceTask>",
                        "<script>"),
                Arguments.of(
                        "<callActivity id='step' calledElement='other'><extensionElements>"
                                + "<operaton:in businessKey=\"${secret('crm/api-token')}\"/></extensionElements>"
                                + "</callActivity>",
                        "'businessKey'"),
                Arguments.of(
                        "<intermediateCatchEvent id='step'><timerEventDefinition><timeDuration>${secret('a/b')}"
                                + "</timeDuration></timerEventDefinition></intermediateCatchEvent>",
                        "<timeDuration>"),
                // more than reading the secret in an input parameter
                Arguments.of(
                        "<serviceTask id='step' operaton:expression='${true}'><extensionElements><operaton:inputOutput>"
                                + "<operaton:inputParameter name='h'>${'Bearer '.concat(secret('crm/api-token'))}"
                                + "</operaton:inputParameter></operaton:inputOutput></extensionElements></serviceTask>",
                        "only ${secret('<name>')} with a literal name"),
                // a name that instance data chooses
                Arguments.of(
                        "<serviceTask id='step' operaton:expression='${true}'><extensionElements><operaton:inputOutput>"
                                + "<operaton:inputParameter name='t'>${secret(secretName)}</operaton:inputParameter>"
                                + "</operaton:inputOutput></extensionElements></serviceTask>",
                        "only ${secret('<name>')} with a literal name"),
                Arguments.of(
                        "<serviceTask id='step' operaton:expression='${true}'><extensionElements><operaton:inputOutput>"
                                + "<operaton:inputParameter name='t'>${secret('../etc/passwd')}</operaton:inputParameter>"
                                + "</operaton:inputOutput></extensionElements></serviceTask>",
                        "Invalid secret name"),
                // double quotes around a name with a single quote: the literal is found, the name is invalid
                Arguments.of(
                        "<serviceTask id='step' operaton:expression='${true}'><extensionElements><operaton:inputOutput>"
                                + "<operaton:inputParameter name='t'>${secret(\"a'b\")}</operaton:inputParameter>"
                                + "</operaton:inputOutput></extensionElements></serviceTask>",
                        "Invalid secret name 'a?b'"),
                Arguments.of(
                        "<serviceTask id='step'><extensionElements><operaton:connector><operaton:connectorId>http"
                                + "</operaton:connectorId><operaton:inputOutput><operaton:inputParameter name='t'>"
                                + "${secret('crm/api-token')}</operaton:inputParameter></operaton:inputOutput>"
                                + "</operaton:connector></extensionElements></serviceTask>",
                        "of a connector"));
    }

    @ParameterizedTest
    @MethodSource("refusedPlaces")
    void everyOtherPlaceIsRefused(String body, String place) {
        Throwable failure = deploy(body);

        assertThat(failure).isNotNull();
        assertThat(failure.getMessage()).contains(place).contains("placement.bpmn");
        assertThat(engine.getRepositoryService()
                        .createDeploymentQuery()
                        .deploymentName("placement")
                        .count())
                .isZero();
    }

    @Test
    void aMessageNameIsRefused() {
        String bpmn = model("<receiveTask id='step' messageRef='m1'/>")
                .replace("name=\"order-paid\"", "name=\"${secret('crm/api-token')}\"");
        Throwable failure = catchThrowable(() -> engine.getRepositoryService()
                .createDeployment()
                .name("placement")
                .addString("placement.bpmn", bpmn)
                .deploy());
        assertThat(failure).hasMessageContaining("the attribute 'name' of <message>");
    }

    @Test
    void theAcceptedFormAndTextThatIsNotAnExpressionDeploy() {
        Throwable failure = deploy("""
                <serviceTask id='step' name='Rotate the secret (yearly)' operaton:expression="${crm.send(token)}">
                  <documentation>Calls ${secret('crm/api-token')} in its input parameter</documentation>
                  <extensionElements>
                    <operaton:inputOutput>
                      <operaton:inputParameter name='token'>${secret('crm/api-token')}</operaton:inputParameter>
                      <operaton:inputParameter name='other'>#{ secret( "erp/password" ) }</operaton:inputParameter>
                      <operaton:inputParameter name='headers'><operaton:map>
                        <operaton:entry key='X-Api-Key'>${secret('crm/api-token')}</operaton:entry>
                      </operaton:map></operaton:inputParameter>
                    </operaton:inputOutput>
                  </extensionElements>
                </serviceTask>
                """);
        assertThat(failure).isNull();
        engine.getRepositoryService()
                .createDeploymentQuery()
                .deploymentName("placement")
                .list()
                .forEach(d -> engine.getRepositoryService().deleteDeployment(d.getId(), true));
    }
}
