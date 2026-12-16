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
package io.github.kthoms.operaton.plugin.idempotentstart;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** The BPMN models of the tests. */
final class Models {

    static final String TASK = "review";

    private Models() {}

    /** Start, user task "review", end: an instance that runs until its task is completed. */
    static BpmnModelInstance waiting(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent("start")
                .userTask(TASK)
                .endEvent()
                .done();
    }

    /** Start, end: an instance that ends in the transaction that starts it. */
    static BpmnModelInstance straightThrough(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .endEvent()
                .done();
    }

    /** Start, a service task that always throws, user task, end: no start ever commits. */
    static BpmnModelInstance failing(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .userTask(TASK)
                .endEvent()
                .done();
    }

    /** Started by the message "order-received", then the user task. */
    static BpmnModelInstance startedByMessage(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent("messageStart")
                .message("order-received")
                .userTask(TASK)
                .endEvent()
                .done();
    }

    /** A parent that calls {@code calledKey} with its own business key, then waits. */
    static BpmnModelInstance callingWithBusinessKey(String key, String calledKey) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .callActivity("call")
                .calledElement(calledKey)
                .operatonInBusinessKey("${execution.processBusinessKey}")
                .userTask(TASK)
                .endEvent()
                .done();
    }

    /** A parent whose service task starts {@code startedKey} with the business key of the variable "key". */
    static BpmnModelInstance startingFromADelegate(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("startOther")
                .operatonClass(StartOther.class)
                .userTask(TASK)
                .endEvent()
                .done();
    }

    /**
     * A waiting process whose model has a start listener on the process (counted by {@link CountingListener}): the
     * guard runs before it.
     */
    static String waitingWithStartListener(String key) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                                  id="d" targetNamespace="http://operaton.org/test">
                  <bpmn:process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                    <bpmn:extensionElements>
                      <operaton:executionListener event="start" class="%s"/>
                    </bpmn:extensionElements>
                    <bpmn:startEvent id="start"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <bpmn:userTask id="review"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <bpmn:endEvent id="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key, CountingListener.class.getName());
    }

    /** User task "review", a service task that sets the business key of the variable "newKey", user task "second". */
    static BpmnModelInstance changingBusinessKey(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .userTask(TASK)
                .serviceTask("changeKey")
                .operatonClass(ChangeBusinessKey.class)
                .userTask("second")
                .endEvent()
                .done();
    }

    /** Sets the business key of the variable "newKey". */
    public static class ChangeBusinessKey implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            execution.setProcessBusinessKey((String) execution.getVariable("newKey"));
        }
    }

    /** Always fails. */
    public static class Boom implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            throw new IllegalStateException("boom");
        }
    }

    /** Starts the process of the variable "otherKey" with the business key of the variable "key". */
    public static class StartOther implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            execution
                    .getProcessEngineServices()
                    .getRuntimeService()
                    .startProcessInstanceByKey(
                            (String) execution.getVariable("otherKey"), (String) execution.getVariable("key"));
        }
    }

    /** Counts its calls. */
    public static class CountingListener implements ExecutionListener {
        static final AtomicInteger CALLS = new AtomicInteger();

        @Override
        public void notify(DelegateExecution execution) {
            CALLS.incrementAndGet();
        }
    }
}
