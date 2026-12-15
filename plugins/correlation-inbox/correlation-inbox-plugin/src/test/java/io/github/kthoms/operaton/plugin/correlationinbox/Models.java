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
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** The BPMN models of the tests: a process that waits for a message after a user task. */
final class Models {

    static final String MESSAGE = "payment";

    private Models() {}

    /** Start, user task "prepare", catch event "wait" for the message "payment", user task "ship", end. */
    static BpmnModelInstance waiting(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .userTask("prepare")
                .intermediateCatchEvent("wait")
                .message(MESSAGE)
                .operatonExecutionListenerClass("end", Deliveries.class)
                .userTask("ship")
                .endEvent()
                .done();
    }

    /** Like {@link #waiting} but a service task after the catch event always throws. */
    static BpmnModelInstance failingAfterTheMessage(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .intermediateCatchEvent("wait")
                .message(MESSAGE)
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    /** A process started by the message "start-order", then a user task. */
    static BpmnModelInstance startedByMessage(String key) {
        return startedByMessage(key, "start-order");
    }

    /** A process started by the given message, then a user task. */
    static BpmnModelInstance startedByMessage(String key, String message) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent("messageStart")
                .message(message)
                .userTask("ship")
                .endEvent()
                .done();
    }

    /**
     * Counts the messages delivered to {@link #waiting} instances: once per leaving of the catch event
     * whose transaction committed ({@link #RUNS} also counts the transactions that rolled back).
     */
    public static class Deliveries implements ExecutionListener {

        static final AtomicInteger COUNT = new AtomicInteger();
        static final ConcurrentMap<String, Integer> BY_INSTANCE = new ConcurrentHashMap<>();
        static final AtomicInteger RUNS = new AtomicInteger();

        @Override
        public void notify(DelegateExecution execution) {
            RUNS.incrementAndGet();
            String instanceId = execution.getProcessInstanceId();
            Context.getCommandContext()
                    .getTransactionContext()
                    .addTransactionListener(TransactionState.COMMITTED, commandContext -> {
                        COUNT.incrementAndGet();
                        BY_INSTANCE.merge(instanceId, 1, Integer::sum);
                    });
        }

        static void reset() {
            COUNT.set(0);
            RUNS.set(0);
            BY_INSTANCE.clear();
        }
    }

    public static class Boom implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            throw new IllegalStateException("the receiving process fails on purpose");
        }
    }
}
