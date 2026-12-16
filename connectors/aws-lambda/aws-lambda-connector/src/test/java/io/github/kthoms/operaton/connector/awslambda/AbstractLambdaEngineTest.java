/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the Lambda plugin
 * pointing at LocalStack, see {@code operaton.cfg.xml}.
 */
abstract class AbstractLambdaEngineTest {

    static final String FUNCTION = LocalStackSupport.FUNCTION;

    static {
        LocalStackSupport.ensureStarted();
        RecordingLambdaStub.ensureStarted();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deployProcesses() {
        var deployment = engine.getRepositoryService().createDeployment().name("lambda-test");
        for (String resource : new String[] {
            "lambda-invoke",
            "lambda-invoke-json",
            "lambda-invoke-boundary",
            "lambda-invoke-catchall",
            "lambda-invoke-async",
            "lambda-delegate"
        }) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    /** The variables every process of the tests reads; override the ones a test cares about. */
    static Map<String, Object> variables(Object request, Object... overrides) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("connection", null);
        variables.put("functionName", FUNCTION);
        variables.put("qualifier", null);
        variables.put("invocationType", "RequestResponse");
        variables.put("onFunctionError", null);
        variables.put("withLog", false);
        variables.put("sendExecutionContext", false);
        variables.put("clientContext", null);
        variables.put("request", request);
        for (int i = 0; i < overrides.length; i += 2) {
            variables.put((String) overrides[i], overrides[i + 1]);
        }
        return variables;
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    /** The id of the end event the instance finished in. */
    static String endEvent(ProcessInstance instance) {
        return engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityType("noneEndEvent")
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("The process instance did not reach an end event"));
    }

    /** The reply without the whitespace of the function's JSON serialisation. */
    static String compact(Object reply) {
        return ((String) reply).replace(" ", "");
    }
}
