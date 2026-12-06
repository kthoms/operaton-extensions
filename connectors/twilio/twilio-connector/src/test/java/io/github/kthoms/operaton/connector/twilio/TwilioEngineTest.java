/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The connectors and the delegates inside a real embedded engine (H2, Connect plugin and {@link
 * TwilioConnectorPlugin} from {@code operaton.cfg.xml}) against the stubbed Twilio. Runs on every declared
 * Operaton minor, including 2.2 where {@code Context.getProcessEngineConfiguration()} throws outside a command.
 */
class TwilioEngineTest {

    static {
        // the engine configuration reads the stub server's port from a system property set by TwilioStub
        TwilioStub.url();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void resetStubs() {
        TwilioStub.reset();
    }

    private static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("twilio-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    /** The process-scope variable; task-local input parameters of the same name are not considered. */
    private static Object historic(ProcessInstance instance, String variable) {
        List<HistoricVariableInstance> values = engine
                .getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .list()
                .stream()
                .filter(v -> instance.getId().equals(v.getActivityInstanceId()))
                .toList();
        assertThat(values).as("process-scope variable " + variable).hasSizeLessThanOrEqualTo(1);
        return values.isEmpty() ? null : values.get(0).getValue();
    }

    private static List<String> activities(ProcessInstance instance) {
        return engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    private static void stubVerification() {
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse().withStatus(201).withBody(TwilioStub.verificationJson("pending", "sms"))));
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson("approved", "sms"))));
    }

    @Test
    void theConnectorsRunAVerifyThenWhatsappTemplateProcessEndToEnd() {
        deploy("twilio-connectors");
        stubVerification();
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson(
                                "queued", "whatsapp:" + TwilioStub.TO, "whatsapp:+14155238886"))));
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse()
                        .withBody(
                                TwilioStub.messageJson("read", "whatsapp:" + TwilioStub.TO, "whatsapp:+14155238886"))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-connectors", Map.of("phone", TwilioStub.TO, "code", "123456", "customer", "Alice"));

        assertThat(activities(instance)).contains("verifyStart", "verifyCheck", "send", "fetch", "end");
        assertThat(historic(instance, "verification")).isEqualTo(TwilioStub.VERIFICATION_SID);
        assertThat(historic(instance, "verifyStatus")).isEqualTo("pending");
        assertThat(historic(instance, "approved")).isEqualTo(true);
        assertThat(historic(instance, "messageSid")).isEqualTo(TwilioStub.MESSAGE_SID);
        assertThat(historic(instance, "messageStatus")).isEqualTo("queued");
        assertThat(historic(instance, "fetchedStatus")).isEqualTo("read");
        assertThat(historic(instance, "fetchedNumSegments")).isEqualTo(1L);
        // the send used the API-key account, whose default is a Messaging Service and which the call overrode
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(
                                equalTo("To=whatsapp%3A%2B15558675310&From=whatsapp%3A%2B14155238886" + "&ContentSid=HX"
                                        + "e".repeat(32) + "&ContentVariables=%7B%221%22%3A%22Alice%22%7D")));
    }

    @Test
    void theDelegatesWriteTheirResultsAsPrefixedVariables() {
        deploy("twilio-delegates");
        stubVerification();
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-delegates", Map.of("phone", TwilioStub.TO, "code", "123456", "customer", "Bob"));

        assertThat(historic(instance, "twilioVerificationSid")).isEqualTo(TwilioStub.VERIFICATION_SID);
        assertThat(historic(instance, "checkApproved")).isEqualTo(true);
        assertThat(historic(instance, "twilioMessageSid")).isEqualTo(TwilioStub.MESSAGE_SID);
        assertThat(historic(instance, "twilioStatus")).isEqualTo("queued");
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&From=%2B15005550006&Body=Hello+Bob")));
    }

    @Test
    void anExpiredVerificationRoutesToTheBoundaryEventThroughTheBpmnError() {
        deploy("twilio-expired");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withStatus(404).withBody(TwilioStub.errorJson(20404, "Not found", 404))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("twilio-expired", Map.of("phone", TwilioStub.TO, "code", "123456"));

        assertThat(activities(instance))
                .contains("verifyCheck", "expired", "handled")
                .doesNotContain("end");
        assertThat((String) historic(instance, "problem"))
                .contains("HTTP 404", "20404")
                .doesNotContain("5558675310");
    }

    @Test
    void aTwilioCodeSelectedInBpmnErrorOnReachesTheMatchingBoundaryEvent() {
        deploy("twilio-unsubscribed");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody(TwilioStub.errorJson(21610, "Attempt to send to unsubscribed recipient", 400))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("twilio-unsubscribed", Map.of("phone", TwilioStub.TO));

        assertThat(activities(instance)).contains("unsubscribed", "handled").doesNotContain("end");
    }

    @Test
    void anUnselectedFailureReachesTheEngineAsAnExceptionWithTheTwilioCode() {
        deploy("twilio-delegates");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(
                        aResponse().withStatus(503).withBody(TwilioStub.errorJson(20503, "Service unavailable", 503))));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "twilio-delegates", Map.of("phone", TwilioStub.TO, "code", "1234", "customer", "x")))
                .isInstanceOf(TwilioApiException.class)
                .hasMessageContaining("HTTP 503")
                .hasMessageContaining("Twilio error 20503")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("5558675310"));
    }

    @Test
    void aMissingRequiredParameterFailsTheTaskLoudly() {
        deploy("twilio-delegates");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "twilio-delegates", Map.of("customer", "x", "code", "1234", "phone", " ")))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("'to' is required");
    }

    @Test
    void theRegistryOutsideACommandFailsWithATwilioExceptionOnEveryOperatonMinor() {
        // Operaton 2.0 and 2.1 return null from Context.getProcessEngineConfiguration() here, 2.2 throws
        // IllegalStateException; neither may surface as a NullPointerException or as the raw exception
        assertThatThrownBy(TwilioAccountRegistry::current)
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("inside a process engine command");
    }

    @Test
    void thePluginHoldsTheRegistryOfItsEngine() {
        TwilioConnectorPlugin plugin =
                (TwilioConnectorPlugin) ((org.operaton.bpm.engine.impl.ProcessEngineImpl) engine.getProcessEngine())
                        .getProcessEngineConfiguration().getProcessEnginePlugins().stream()
                                .filter(TwilioConnectorPlugin.class::isInstance)
                                .findFirst()
                                .orElseThrow();
        assertThat(plugin.getRegistry().account(null).account()).isEqualTo("main");
        assertThat(plugin.getRegistry().account("key").config().getApiKeySid()).isEqualTo(TwilioStub.API_KEY_SID);
    }

    // --- delegates in a multi-instance task, fetch connector, account selection ---------------------

    @Test
    void aDelegateInAParallelMultiInstanceTaskIgnoresLoopCounterAndCanOmitPhoneNumbersFromTheResults() {
        deploy("twilio-multiinstance");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-multiinstance",
                        Map.of("phones", List.of("+15558675310", "+15558675311", "+15558675312")));

        TwilioStub.SERVER.verify(3, postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH)));
        assertThat(activities(instance)).contains("end");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("twilioTo")
                        .count())
                .as("the omitted result is not written")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("twilioStatus")
                        .count())
                .as("results are written at process scope, one variable shared by the instances")
                .isEqualTo(1);
    }

    @Test
    void theFetchConnectorRunsInAnEngine() {
        deploy("twilio-fetch");
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse()
                        .withBody(TwilioStub.messageJson("undelivered", TwilioStub.TO, TwilioStub.FROM)
                                .replace("\"error_code\":null", "\"error_code\":30005"))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("twilio-fetch", Map.of("sid", TwilioStub.MESSAGE_SID));

        assertThat(historic(instance, "fetchStatus")).isEqualTo("undelivered");
        assertThat(historic(instance, "fetchError")).isEqualTo(30005L);
    }

    @Test
    void theAccountParameterSelectsTheAccountAndAnUnknownAccountFailsTheTask() {
        deploy("twilio-account");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        engine.getRuntimeService()
                .startProcessInstanceByKey("twilio-account", Map.of("acct", "key", "phone", TwilioStub.TO));
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&MessagingServiceSid="
                                + TwilioStub.MESSAGING_SERVICE_SID + "&Body=Hi")));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("twilio-account", Map.of("acct", "nope", "phone", TwilioStub.TO)))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("Unknown Twilio account")
                .hasMessageContaining("main")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("5558675310"));
        TwilioStub.SERVER.verify(1, postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH)));
    }

    // --- failure state ------------------------------------------------------------------------

    @Test
    void aFailureAfterASuccessfulSendRollsTheInstanceBackButCannotUnsendTheMessage() {
        deploy("twilio-rollback");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse().withStatus(404).withBody(TwilioStub.errorJson(20404, "Not found", 404))));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("twilio-rollback", Map.of("phone", TwilioStub.TO)))
                .isInstanceOf(TwilioApiException.class)
                .hasMessageContaining("Twilio error 20404");

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("twilio-rollback")
                        .count())
                .as("no instance survives the failed command")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("twilio-rollback")
                        .count())
                .isZero();
        // documented: the message was already handed to Twilio, the engine transaction cannot undo that
        TwilioStub.SERVER.verify(1, postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH)));
    }

    @Test
    void aFailingAsyncTaskKeepsTheInstanceAtTheTaskAndRaisesAnIncidentWithTheTwilioCode() {
        deploy("twilio-async");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH))
                .willReturn(aResponse().withStatus(400).withBody(TwilioStub.errorJson(21211, "Invalid To", 400))));
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("twilio-async", Map.of("phone", TwilioStub.TO));
        var job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("Twilio error 21211");

        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(job.getId())
                        .singleResult()
                        .getRetries())
                .isZero();
        var incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage()).contains("Twilio error 21211").doesNotContain("5558675310");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .active()
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRuntimeService().getActiveActivityIds(instance.getId()))
                .containsExactly("verifyStart");
        TwilioStub.SERVER.verify(1, postRequestedFor(urlPathEqualTo(TwilioStub.VERIFICATIONS_PATH)));
    }

    // --- transient code variable --------------------------------------------------------------

    @Test
    void theConnectorReadsTheCodeFromATransientVariableAndNothingIsPersisted() {
        deploy("twilio-code-variable");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.CHECK_PATH))
                .willReturn(aResponse().withBody(TwilioStub.verificationJson("approved", "sms"))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-code-variable",
                        Variables.createVariables()
                                .putValue("phone", TwilioStub.TO)
                                .putValueTyped("otp", Variables.stringValue("654321", true)));

        assertThat(historic(instance, "approved")).isEqualTo(true);
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.CHECK_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&Code=654321")));
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .list())
                .noneMatch(v -> "654321".equals(String.valueOf(v.getValue())) || "otp".equals(v.getName()));
        assertThat(engine.getHistoryService()
                        .createHistoricDetailQuery()
                        .processInstanceId(instance.getId())
                        .variableUpdates()
                        .list())
                .noneMatch(d -> d.toString().contains("654321"));
    }

    @Test
    void aPersistedVariableIsRefusedAsTheCodeSource() {
        deploy("twilio-code-variable");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "twilio-code-variable", Map.of("phone", TwilioStub.TO, "otp", "654321")))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("not transient")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("654321"));
        TwilioStub.SERVER.verify(0, postRequestedFor(urlPathEqualTo(TwilioStub.CHECK_PATH)));
    }

    // --- what the history keeps of a code ---------------------------------------------------------

    /** Names of every historic variable instance and variable update detail whose value is {@code value}. */
    private static List<String> holdersOf(ProcessInstance instance, String value) {
        List<String> holders = new java.util.ArrayList<>();
        engine
                .getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list()
                .stream()
                .filter(v -> value.equals(String.valueOf(v.getValue())))
                .forEach(v -> holders.add("instance:" + v.getName()));
        engine
                .getHistoryService()
                .createHistoricDetailQuery()
                .processInstanceId(instance.getId())
                .variableUpdates()
                .list()
                .stream()
                .filter(d -> d instanceof org.operaton.bpm.engine.history.HistoricVariableUpdate)
                .map(d -> (org.operaton.bpm.engine.history.HistoricVariableUpdate) d)
                .filter(d -> value.equals(String.valueOf(d.getValue())))
                .forEach(d -> holders.add("detail:" + d.getVariableName()));
        return holders;
    }

    @Test
    void aConnectorInputIsNotHistorisedOnlyTheSourceVariableIs() {
        deploy("twilio-secret-connector");
        stubVerification();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-secret-connector", Map.of("phone", TwilioStub.TO, "userCode", "135790"));

        assertThat(holdersOf(instance, "135790"))
                .allMatch(h -> h.endsWith(":userCode"))
                .isNotEmpty();
    }

    @Test
    void aDelegateInputMappingIsALocalVariableAndTheHistoryKeepsItToo() {
        deploy("twilio-secret-delegate");
        stubVerification();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-secret-delegate", Map.of("phone", TwilioStub.TO, "userCode", "135790"));

        assertThat(holdersOf(instance, "135790")).contains("instance:code", "instance:userCode");
    }

    @Test
    void aDelegateReadsATransientCodeVariableAndTheHistoryKeepsNoCode() {
        deploy("twilio-code-delegate");
        stubVerification();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-code-delegate",
                        Variables.createVariables()
                                .putValue("phone", TwilioStub.TO)
                                .putValueTyped("otp", Variables.stringValue("246810", true)));

        assertThat(historic(instance, "twilioApproved")).isEqualTo(true);
        assertThat(holdersOf(instance, "246810")).isEmpty();
        TwilioStub.SERVER.verify(
                1,
                postRequestedFor(urlPathEqualTo(TwilioStub.CHECK_PATH))
                        .withRequestBody(equalTo("To=%2B15558675310&Code=246810")));
    }

    // --- delegates: scope, omitResults, async code ---------------------------------------------------

    @Test
    void aDelegateWithInputMappingsIsUnaffectedByACredentialNamedProcessVariable() {
        deploy("twilio-delegates");
        stubVerification();
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-delegates",
                        Map.of(
                                "phone",
                                TwilioStub.TO,
                                "code",
                                "123456",
                                "customer",
                                "Bob",
                                "password",
                                "p",
                                "token",
                                "t",
                                "headers",
                                "h"));

        assertThat(historic(instance, "twilioStatus")).isEqualTo("queued");
    }

    @Test
    void aDelegateWithoutInputMappingSeesTheProcessVariablesSoACredentialNamedOneFailsIt() {
        deploy("twilio-delegate-no-io");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        ProcessInstance ok = engine.getRuntimeService()
                .startProcessInstanceByKey("twilio-delegate-no-io", Map.of("to", TwilioStub.TO, "body", "x"));
        assertThat(historic(ok, "twilioStatus")).isEqualTo("queued");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "twilio-delegate-no-io", Map.of("to", TwilioStub.TO, "body", "x", "password", "leak")))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("credentials and endpoints are configuration")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("leak"));
        TwilioStub.SERVER.verify(1, postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH)));
    }

    @Test
    void aTypoInOmitResultsFailsBeforeAnyMessageIsSent() {
        deploy("twilio-omit-typo");
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("twilio-omit-typo", Map.of("phone", TwilioStub.TO)))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("'omitResults' names 'frm'");
        TwilioStub.SERVER.verify(0, postRequestedFor(urlPathEqualTo(TwilioStub.MESSAGES_PATH)));
    }

    @Test
    void aTransientCodeDoesNotSurviveAnAsyncBoundaryAndTheMessageSaysSo() {
        deploy("twilio-code-async");
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-code-async",
                        Variables.createVariables()
                                .putValue("phone", TwilioStub.TO)
                                .putValueTyped("otp", Variables.stringValue("654321", true)));
        var job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("does not exist")
                .hasMessageContaining("transaction boundary")
                .hasMessageContaining("asyncBefore");
        TwilioStub.SERVER.verify(0, postRequestedFor(urlPathEqualTo(TwilioStub.CHECK_PATH)));
    }
}
