/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the SMS plugin, whose
 * providers point at an in-JVM WireMock server standing in for Twilio, Vonage and a gateway; see
 * {@code operaton.cfg.xml}.
 */
abstract class AbstractSmsEngineTest {

    static final WireMockServer WIREMOCK;

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        System.setProperty("sms.test.wiremock", "http://localhost:" + WIREMOCK.port());
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
    }

    /**
     * Send jobs are bound to no execution, so deleting a test's deployment leaves them behind (as it would in
     * production): every test starts without them.
     */
    @BeforeEach
    @AfterEach
    void deleteSendJobs() {
        for (JobEntity job : sendJobs()) {
            engine.getManagementService().deleteJob(job.getId());
        }
    }

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("sms-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String key, Object... keysAndValues) {
        Map<String, Object> variables = new HashMap<>();
        for (String name : new String[] {"cfg", "to", "from", "text", "mode"}) {
            variables.put(name, null);
        }
        for (int i = 0; i < keysAndValues.length; i += 2) {
            variables.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        if (value == null) {
            throw new AssertionError("no variable '" + variable + "' in process instance " + instance.getId());
        }
        return value.getValue();
    }

    static TypedValue historicTyped(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        if (value == null) {
            throw new AssertionError("no variable '" + variable + "' in process instance " + instance.getId());
        }
        return value.getTypedValue();
    }

    static boolean ended(ProcessInstance instance) {
        return engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count()
                == 0;
    }

    static SmsProviderRegistry registry() {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration();
        return find(configuration.getProcessEnginePlugins());
    }

    private static SmsProviderRegistry find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SmsConnectorPlugin sms) {
                return sms.getRegistry();
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                return find(composite.getPlugins());
            }
        }
        throw new AssertionError("SmsConnectorPlugin is not registered");
    }

    static SmsCallbackHandler handler() {
        return new SmsCallbackHandler(engine.getProcessEngine(), registry());
    }

    /** The send jobs ({@value SmsSendJobHandler#TYPE}) that exist now. */
    static List<JobEntity> sendJobs() {
        return engine.getManagementService().createJobQuery().list().stream()
                .map(JobEntity.class::cast)
                .filter(job -> SmsSendJobHandler.TYPE.equals(job.getJobHandlerType()))
                .toList();
    }

    /** Runs every send job once, as the job executor would; returns how many ran. */
    static int runSendJobs() {
        List<JobEntity> jobs = sendJobs();
        for (JobEntity job : jobs) {
            engine.getManagementService().executeJob(job.getId());
        }
        return jobs.size();
    }

    /** The stored message of a send job, as JSON text; {@code null} when it was deleted. */
    static String storedMessage(String payloadId) {
        return configuration().getCommandExecutorTxRequired().execute(context -> {
            ByteArrayEntity stored = context.getDbEntityManager().selectById(ByteArrayEntity.class, payloadId);
            return stored == null ? null : new String(stored.getBytes(), StandardCharsets.UTF_8);
        });
    }

    static ProcessEngineConfigurationImpl configuration() {
        return (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration();
    }

    /** The value of a variable of the running process instance itself. */
    static Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }
}
