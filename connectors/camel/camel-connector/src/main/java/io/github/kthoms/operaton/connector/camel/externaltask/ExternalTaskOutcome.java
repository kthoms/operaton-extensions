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

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.operaton.bpm.engine.ExternalTaskService;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns the result of a route into the answer to an external task. Derived from {@code TaskProcessor} of
 * camunda-bpm-camel.
 * <ul>
 * <li>the exchange failed with a {@link BpmnError}: BPMN error with its code and message;</li>
 * <li>the exchange failed otherwise: failure with the exception message and stack trace, retries as the
 * {@link RetryPolicy} says (no retries left: an incident);</li>
 * <li>the message has the header {@code CamelOperatonBpmErrorCode}: BPMN error with that code and the message of the
 * header {@code CamelOperatonBpmErrorMessage}, as in {@code CamelSender};</li>
 * <li>the body is the {@link String} {@code OperatonBpmExternalTaskIgnore}: nothing is done, the task stays locked;</li>
 * <li>otherwise the task is completed, with the body as variables when it is a {@link Map}. Any other body, a
 * {@link String} included, completes it without variables: a text reply never raises a BPMN error (this differs from
 * camunda-bpm-camel).</li>
 * </ul>
 */
public final class ExternalTaskOutcome {

    private static final Logger LOG = LoggerFactory.getLogger(ExternalTaskOutcome.class);
    private static final int OPTIMISTIC_LOCKING_ATTEMPTS = 3;

    /** The task as the engine knows it: identifier, the worker that locked it and its retries. */
    public record Task(String id, String workerId, Integer retries) {}

    private ExternalTaskOutcome() {}

    /**
     * @param completeOnSuccess false: only a failed exchange is reported to the engine
     * @param storable turns each value of a map body into a value the engine can store (a text longer than the
     *     string-variable-limit becomes a JSON object value, see {@code OperatonBpmEndpoint#storable}); when it throws,
     *     the task fails (retries, incident) instead of staying locked
     */
    public static void apply(
            ExternalTaskService service,
            Task task,
            Exchange exchange,
            RetryPolicy policy,
            boolean completeOnSuccess,
            UnaryOperator<Object> storable) {
        Exception failure = exchange.getException();
        if (failure != null) {
            BpmnError bpmnError = findBpmnError(failure);
            if (bpmnError != null) {
                withRetryOnConflict(() -> service.handleBpmnError(
                        task.id(), task.workerId(), bpmnError.getErrorCode(), bpmnError.getMessage()));
                return;
            }
            SetExternalTaskRetries annotation = findAnnotation(failure);
            int retries = policy.retriesLeft(task.retries(), annotation);
            long timeout = policy.timeout(task.retries(), annotation);
            String message = failure.getMessage() != null
                    ? failure.getMessage()
                    : failure.getClass().getName();
            String details = stackTrace(failure);
            // the message may quote business data: only the type is logged, the engine keeps the message in the
            // incident
            LOG.warn(
                    "External task {} failed with {}, {} retries left",
                    task.id(),
                    failure.getClass().getName(),
                    retries);
            withRetryOnConflict(
                    () -> service.handleFailure(task.id(), task.workerId(), message, details, retries, timeout));
            return;
        }
        if (!completeOnSuccess) {
            return;
        }
        Message message = exchange.getMessage();
        String errorCode = message.getHeader(EXCHANGE_HEADER_ERROR_CODE, String.class);
        if (errorCode != null) {
            String errorMessage = message.getHeader(EXCHANGE_HEADER_ERROR_MESSAGE, String.class);
            withRetryOnConflict(() -> service.handleBpmnError(task.id(), task.workerId(), errorCode, errorMessage));
            return;
        }
        Object body = message.getBody();
        if (EXCHANGE_RESPONSE_IGNORE.equals(body)) {
            return;
        } else if (body instanceof Map<?, ?> map) {
            Map<String, Object> variables = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name)) {
                    // the reply cannot be used: fail the task (retries, incident) instead of leaving it locked
                    exchange.setException(new IllegalArgumentException(
                            "The reply body of external task " + task.id() + " has a key that is not a string ("
                                    + (entry.getKey() == null
                                            ? "null"
                                            : entry.getKey().getClass().getName()) + ")"));
                    apply(service, task, exchange, policy, completeOnSuccess, storable);
                    return;
                }
                try {
                    variables.put(name, storable.apply(entry.getValue()));
                } catch (RuntimeException e) {
                    // the reply cannot be stored (a long text and no JSON serializer in the engine): fail the task
                    // with the reason instead of leaving it locked or completing it without the value
                    exchange.setException(e);
                    apply(service, task, exchange, policy, completeOnSuccess, storable);
                    return;
                }
            }
            withRetryOnConflict(() -> service.complete(task.id(), task.workerId(), variables));
        } else {
            withRetryOnConflict(() -> service.complete(task.id(), task.workerId()));
        }
    }

    private static BpmnError findBpmnError(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof BpmnError bpmnError) {
                return bpmnError;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    private static SetExternalTaskRetries findAnnotation(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            SetExternalTaskRetries annotation = t.getClass().getAnnotation(SetExternalTaskRetries.class);
            if (annotation != null) {
                return annotation;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    private static String stackTrace(Throwable t) {
        StringWriter writer = new StringWriter();
        t.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    /** A concurrent change of the same task is retried a few times; then the exception is thrown. */
    private static void withRetryOnConflict(Runnable action) {
        for (int attempt = 1; ; attempt++) {
            try {
                action.run();
                return;
            } catch (OptimisticLockingException e) {
                if (attempt >= OPTIMISTIC_LOCKING_ATTEMPTS) {
                    throw e;
                }
                LOG.debug("Optimistic locking on external task, attempt {}", attempt, e);
            }
        }
    }
}
