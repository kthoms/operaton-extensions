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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.support.ScheduledPollConsumer;
import org.operaton.bpm.engine.ExternalTaskService;
import org.operaton.bpm.engine.externaltask.ExternalTaskQueryTopicBuilder;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code from("operaton-bpm:poll-externalTasks?topic=...")}: fetches and locks external tasks of a topic and sends
 * each to the route as an exchange: the body is the variables as a {@code Map}, the headers carry the task, its
 * attempts and retries, the exchange properties the process ids and the priority. Tasks are processed one after
 * the other, in priority order. The route's result answers the task, see {@link ExternalTaskOutcome}; with
 * {@code async=true} only a failure is reported and the task stays locked until {@code async-externalTask}
 * answers it. Derived from {@code BatchConsumer} of camunda-bpm-camel.
 */
public class ExternalTaskConsumer extends ScheduledPollConsumer {

    private static final Logger LOG = LoggerFactory.getLogger(ExternalTaskConsumer.class);

    private final OperatonBpmEndpoint endpoint;
    private final RetryPolicy policy;
    private final long lockDuration;
    private final List<String> variablesToFetch;
    private final String workerId;

    public ExternalTaskConsumer(OperatonBpmEndpoint endpoint, Processor processor) {
        super(endpoint, processor);
        this.endpoint = endpoint;
        this.policy = endpoint.retryPolicy();
        this.lockDuration = endpoint.lockDurationMillis();
        this.variablesToFetch = endpoint.variablesToFetchList();
        this.workerId = endpoint.getWorkerId() != null ? endpoint.getWorkerId() : endpoint.getEndpointUri();
        if (endpoint.getMaxTasksPerPoll() < 1) {
            throw new IllegalArgumentException("maxTasksPerPoll must be at least 1: " + endpoint.getEndpointUri());
        }
    }

    @Override
    protected int poll() throws Exception {
        ExternalTaskService service = endpoint.getProcessEngine().getExternalTaskService();
        ExternalTaskQueryTopicBuilder fetch = service.fetchAndLock(endpoint.getMaxTasksPerPoll(), workerId, true)
                .topic(endpoint.getTopic(), lockDuration);
        if (variablesToFetch != null) {
            fetch.variables(variablesToFetch);
        }
        if (endpoint.isDeserializeVariables()) {
            fetch.enableCustomObjectDeserialization();
        }
        List<LockedExternalTask> tasks = fetch.execute();
        int processed = 0;
        for (LockedExternalTask task : tasks) {
            if (!isRunAllowed()) {
                // stopping: give the remaining tasks back instead of holding the lock until it expires
                service.unlock(task.getId());
                continue;
            }
            if (isLockExpired(task)) {
                // the tasks of a poll are locked at fetch time but worked one after the other: this lock ran out while
                // earlier tasks were processed, so another worker may have fetched the task, and the route must not
                // run twice
                LOG.warn(
                        "Skipping external task {}: its lock expired before the route could start (lockDuration {} ms"
                                + " is too short for maxTasksPerPoll {} route runs)",
                        task.getId(),
                        lockDuration,
                        endpoint.getMaxTasksPerPoll());
                continue;
            }
            handle(service, task);
            processed++;
        }
        return processed;
    }

    private static boolean isLockExpired(LockedExternalTask task) {
        return task.getLockExpirationTime() != null
                && task.getLockExpirationTime().before(new java.util.Date());
    }

    /**
     * The variables of the task as the message body. A variable that holds a serialized Java object is only read
     * when {@code deserializeVariables=true}; otherwise it fails the task instead of being deserialized.
     */
    private static Map<String, Object> variables(LockedExternalTask task) {
        Map<String, Object> result = new LinkedHashMap<>();
        VariableMap variables = task.getVariables();
        for (String name : variables.keySet()) {
            TypedValue typed = variables.getValueTyped(name);
            if (typed instanceof ObjectValue object && !object.isDeserialized()) {
                throw new IllegalStateException("Variable '" + name + "' of external task " + task.getId()
                        + " is a serialized object (" + object.getType().getName() + "); set"
                        + " deserializeVariables=true on the endpoint to read serialized objects (only for variables"
                        + " that your own processes write)");
            }
            result.put(name, typed == null ? null : typed.getValue());
        }
        return result;
    }

    private void handle(ExternalTaskService service, LockedExternalTask task) {
        Exchange exchange = createExchange(true);
        try {
            exchange.getMessage().setHeader(EXCHANGE_HEADER_TASK, task);
            exchange.getMessage().setHeader(EXCHANGE_HEADER_TASKID, task.getId());
            exchange.getMessage().setHeader(EXCHANGE_HEADER_RETRIESLEFT, policy.retriesLeft(task.getRetries(), null));
            exchange.getMessage()
                    .setHeader(EXCHANGE_HEADER_ATTEMPTSSTARTED, policy.attemptsStarted(task.getRetries(), null));
            exchange.setProperty(EXCHANGE_HEADER_PROCESS_INSTANCE_ID, task.getProcessInstanceId());
            exchange.setProperty(EXCHANGE_HEADER_PROCESS_DEFINITION_ID, task.getProcessDefinitionId());
            exchange.setProperty(EXCHANGE_HEADER_PROCESS_DEFINITION_KEY, task.getProcessDefinitionKey());
            exchange.setProperty(EXCHANGE_HEADER_PROCESS_PRIO, task.getPriority());
            if (task.getBusinessKey() != null) {
                exchange.setProperty(EXCHANGE_HEADER_BUSINESS_KEY, task.getBusinessKey());
            }
            try {
                exchange.getMessage().setBody(variables(task));
                getProcessor().process(exchange);
            } catch (Exception e) {
                // a task whose variables cannot be handed to the route fails like a task the route failed
                exchange.setException(e);
            }
            ExternalTaskOutcome.apply(
                    service,
                    new ExternalTaskOutcome.Task(task.getId(), task.getWorkerId(), task.getRetries()),
                    exchange,
                    policy,
                    !endpoint.isAsync(),
                    endpoint::storable);
        } catch (RuntimeException e) {
            // the engine refused the answer (task cancelled meanwhile, lock lost): visible, and the poll goes on
            getExceptionHandler().handleException("Could not answer external task " + task.getId(), exchange, e);
        } finally {
            releaseExchange(exchange, true);
        }
    }
}
