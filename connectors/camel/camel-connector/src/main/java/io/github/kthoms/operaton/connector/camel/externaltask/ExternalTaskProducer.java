/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-camel (Apache-2.0)
 * and adapted to Operaton and Camel 4 by the Operaton Extensions contributors.
 */
package io.github.kthoms.operaton.connector.camel.externaltask;

import static io.github.kthoms.operaton.connector.camel.OperatonBpmConstants.*;

import io.github.kthoms.operaton.connector.camel.OperatonBpmEndpoint;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultProducer;
import org.apache.camel.support.SynchronizationAdapter;
import org.operaton.bpm.engine.ExternalTaskService;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code to("operaton-bpm:async-externalTask")}: answers an external task that was polled with {@code async=true},
 * identified by the header {@code CamelOperatonBpmExternalTaskId} (or {@code CamelOperatonBpmExternalTask}). The exchange is
 * interpreted as in {@link ExternalTaskOutcome}. The options {@code topic} and {@code workerId}, when set, are checked
 * against the task. A task that does not exist any more fails the exchange with a
 * {@link NoSuchExternalTaskException}. With {@code onCompletion=true} the task is answered when the whole route is
 * done, so that an exception of any step of the route (also after this endpoint) fails the task. Derived from
 * {@code CamundaBpmProcessExternalTaskEndpointImpl} of camunda-bpm-camel.
 */
public class ExternalTaskProducer extends DefaultProducer {

    private static final Logger LOG = LoggerFactory.getLogger(ExternalTaskProducer.class);

    private final OperatonBpmEndpoint endpoint;
    private final RetryPolicy policy;

    public ExternalTaskProducer(OperatonBpmEndpoint endpoint) {
        super(endpoint);
        this.endpoint = endpoint;
        this.policy = endpoint.retryPolicy();
    }

    @Override
    public void process(Exchange exchange) {
        String taskId = exchange.getMessage().getHeader(EXCHANGE_HEADER_TASKID, String.class);
        if (taskId == null) {
            LockedExternalTask locked = exchange.getMessage().getHeader(EXCHANGE_HEADER_TASK, LockedExternalTask.class);
            taskId = locked != null ? locked.getId() : null;
        }
        if (taskId == null) {
            throw new IllegalArgumentException("The exchange has neither the header " + EXCHANGE_HEADER_TASKID + " nor "
                    + EXCHANGE_HEADER_TASK + ": no external task to answer");
        }
        ExternalTaskService service = endpoint.getProcessEngine().getExternalTaskService();
        ExternalTask task =
                service.createExternalTaskQuery().externalTaskId(taskId).singleResult();
        if (task == null) {
            throw new NoSuchExternalTaskException("The external task '" + taskId + "' does not exist any more: it was"
                    + " completed or cancelled, for example by an interrupting boundary event");
        }
        if (endpoint.getWorkerId() != null && !endpoint.getWorkerId().equals(task.getWorkerId())) {
            throw new IllegalStateException("The external task '" + taskId + "' is locked by the worker '"
                    + task.getWorkerId() + "', not by the configured worker '" + endpoint.getWorkerId() + "'");
        }
        if (endpoint.getTopic() != null && !endpoint.getTopic().equals(task.getTopicName())) {
            throw new IllegalStateException("The external task '" + taskId + "' belongs to the topic '"
                    + task.getTopicName() + "', not to the configured topic '" + endpoint.getTopic() + "'");
        }
        ExternalTaskOutcome.Task answered =
                new ExternalTaskOutcome.Task(task.getId(), task.getWorkerId(), task.getRetries());
        if (!endpoint.isOnCompletion()) {
            ExternalTaskOutcome.apply(service, answered, exchange, policy, true, endpoint::storable);
            return;
        }
        // answer when the whole route is done, so that an exception of the steps after this endpoint fails the task
        exchange.getExchangeExtension().addOnCompletion(new SynchronizationAdapter() {
            @Override
            public void onDone(Exchange done) {
                try {
                    ExternalTaskOutcome.apply(service, answered, done, policy, true, endpoint::storable);
                } catch (RuntimeException e) {
                    // the route is over: nobody can receive the exception, so it is logged (type only, no payload)
                    LOG.error(
                            "Could not answer external task {} on completion of the route: {}",
                            answered.id(),
                            e.getClass().getName(),
                            e);
                }
            }
        });
    }
}
