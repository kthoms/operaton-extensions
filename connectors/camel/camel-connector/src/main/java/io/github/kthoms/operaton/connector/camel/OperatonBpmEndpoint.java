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
package io.github.kthoms.operaton.connector.camel;

import io.github.kthoms.operaton.connector.camel.externaltask.ExternalTaskConsumer;
import io.github.kthoms.operaton.connector.camel.externaltask.ExternalTaskProducer;
import io.github.kthoms.operaton.connector.camel.externaltask.RetryPolicy;
import io.github.kthoms.operaton.connector.camel.internal.LongText;
import io.github.kthoms.operaton.connector.camel.producer.MessageProducer;
import io.github.kthoms.operaton.connector.camel.producer.SignalProducer;
import io.github.kthoms.operaton.connector.camel.producer.StartProcessProducer;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.camel.Consumer;
import org.apache.camel.Processor;
import org.apache.camel.Producer;
import org.apache.camel.support.ScheduledPollEndpoint;
import org.apache.camel.util.TimeUtils;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Endpoint {@code operaton-bpm:<operation>?...} of the {@link OperatonBpmComponent}. The options are bean properties
 * that Camel sets from the URI; each operation validates the options it needs when its producer or consumer is
 * created and rejects the ones that make no sense for it. The polling options of a Camel scheduled consumer
 * ({@code delay}, {@code initialDelay}, {@code scheduler}, ...) apply to {@code poll-externalTasks}.
 */
public class OperatonBpmEndpoint extends ScheduledPollEndpoint {

    /** Milliseconds as a number, {@code 1h15m30s250ms} style, or an ISO-8601 duration: what Camel's parser reads. */
    private static final java.util.regex.Pattern DURATION =
            java.util.regex.Pattern.compile("\\d+|(?=\\d)(\\d+h)?(\\d+m)?(\\d+s)?(\\d+ms)?|[Pp][-+\\w.]*");

    private final OperatonBpmOperation operation;

    // start, signal (activityId), message
    private String processDefinitionKey;
    private String copyBodyAsVariable = OperatonBpmConstants.DEFAULT_BODY_VARIABLE;
    private boolean copyHeaders;
    private boolean copyProperties;
    private String copyVariablesToOutBody;
    private String tenantId;
    // message, signal
    private String messageName;
    private String activityId;
    private String signalName;
    private String correlationKeyName;
    // external tasks
    private String topic;
    private String workerId;
    private String lockDuration = "60s";
    private int maxTasksPerPoll = 5;
    private int retries;
    private String retryTimeout = "500ms";
    private String retryTimeouts;
    private String variablesToFetch;
    private boolean deserializeVariables;
    private boolean async;
    private boolean onCompletion;

    public OperatonBpmEndpoint(String endpointUri, OperatonBpmComponent component, OperatonBpmOperation operation) {
        super(endpointUri, component);
        this.operation = operation;
    }

    @Override
    public OperatonBpmComponent getComponent() {
        return (OperatonBpmComponent) super.getComponent();
    }

    public ProcessEngine getProcessEngine() {
        return getComponent().getProcessEngine();
    }

    /**
     * A variable value the engine can store: a text longer than the component's string-variable-limit (a string
     * variable holds at most 2000 characters on Oracle and 4000 on the other databases) becomes a JSON object value
     * that reads back as the same {@code String}; everything else is returned as it is. The one place every String
     * this endpoint hands to the engine passes through.
     *
     * @throws IllegalStateException when a text needs a JSON object value and the engine has no JSON serializer
     */
    public Object storable(Object value) {
        int limit = getComponent().getStringVariableLimit();
        if (value instanceof String text && text.length() > limit) {
            if (!(getProcessEngine().getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl)) {
                throw new IllegalStateException("The process engine's configuration is a "
                        + getProcessEngine()
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName()
                        + ", not an engine configuration: cannot tell whether a text of " + text.length()
                        + " characters can be stored as a JSON object value");
            }
            return LongText.textValue(text, limit, impl);
        }
        return value;
    }

    /** The map with every value passed through {@link #storable(Object)}. */
    public Map<String, Object> storableVariables(Map<String, Object> variables) {
        Map<String, Object> result = new HashMap<>();
        variables.forEach((name, value) -> result.put(name, storable(value)));
        return result;
    }

    public OperatonBpmOperation getOperation() {
        return operation;
    }

    @Override
    public Producer createProducer() {
        checkOnCompletion();
        return switch (operation) {
            case START -> {
                forbid("messageName", messageName, "signalName", signalName, "activityId", activityId);
                yield new StartProcessProducer(this);
            }
            case MESSAGE -> {
                require("messageName", messageName);
                forbid(
                        "signalName",
                        signalName,
                        "activityId",
                        activityId,
                        "processDefinitionKey",
                        processDefinitionKey);
                yield new MessageProducer(this);
            }
            case SIGNAL -> {
                if ((signalName == null) == (activityId == null)) {
                    throw new IllegalArgumentException(
                            "operaton-bpm:signal needs exactly one of signalName (broadcast a signal) and activityId"
                                    + " (signal a receive task or an event waiting in that activity): "
                                    + getEndpointUri());
                }
                yield new SignalProducer(this);
            }
            case ASYNC_EXTERNAL_TASK -> new ExternalTaskProducer(this);
            case POLL_EXTERNAL_TASKS ->
                throw new IllegalArgumentException(
                        "operaton-bpm:poll-externalTasks is a consumer endpoint (from(...)), it cannot be used as a"
                                + " producer: " + getEndpointUri());
        };
    }

    @Override
    public Consumer createConsumer(Processor processor) throws Exception {
        if (operation != OperatonBpmOperation.POLL_EXTERNAL_TASKS) {
            throw new IllegalArgumentException("operaton-bpm:" + operation.identifier()
                    + " is a producer endpoint (to(...)), only poll-externalTasks can be consumed: "
                    + getEndpointUri());
        }
        checkOnCompletion();
        require("topic", topic);
        ExternalTaskConsumer consumer = new ExternalTaskConsumer(this, processor);
        configureConsumer(consumer);
        return consumer;
    }

    @Override
    public boolean isSingleton() {
        return true;
    }

    /** The retry policy of the external task operations. */
    public RetryPolicy retryPolicy() {
        if (retries < 0) {
            throw new IllegalArgumentException(
                    "Option retries must not be negative: " + retries + " (" + getEndpointUri() + ")");
        }
        return new RetryPolicy(retries, millis("retryTimeout", retryTimeout), retryTimeoutsMillis());
    }

    /** @return the lock duration in milliseconds */
    public long lockDurationMillis() {
        return millis("lockDuration", lockDuration);
    }

    /** @return the variables to fetch, {@code null} for all */
    public List<String> variablesToFetchList() {
        if (variablesToFetch == null) {
            return null;
        }
        if (variablesToFetch.isBlank()) {
            return List.of();
        }
        return Arrays.stream(variablesToFetch.split(",")).map(String::trim).toList();
    }

    private long[] retryTimeoutsMillis() {
        if (retryTimeouts == null) {
            return new long[0];
        }
        return Arrays.stream(retryTimeouts.split(","))
                .mapToLong(value -> millis("retryTimeouts", value.trim()))
                .toArray();
    }

    private static long millis(String option, String value) {
        String problem = "Option " + option + " is not a duration (for example 500ms, 30s, 5m): '" + value + "'";
        if (value == null || !DURATION.matcher(value).matches()) {
            throw new IllegalArgumentException(problem);
        }
        Duration duration;
        try {
            duration = TimeUtils.toDuration(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(problem, e);
        }
        if (duration == null || duration.isNegative()) {
            throw new IllegalArgumentException(problem);
        }
        return duration.toMillis();
    }

    private void checkOnCompletion() {
        if (onCompletion && operation != OperatonBpmOperation.ASYNC_EXTERNAL_TASK) {
            throw new IllegalArgumentException("operaton-bpm:" + operation.identifier()
                    + " does not support the option onCompletion: " + getEndpointUri());
        }
    }

    private void require(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "operaton-bpm:" + operation.identifier() + " needs the option " + name + ": " + getEndpointUri());
        }
    }

    /** Pairs of option name and value; an option that is set makes no sense for the operation. */
    private void forbid(String... namesAndValues) {
        for (int i = 0; i < namesAndValues.length; i += 2) {
            if (namesAndValues[i + 1] != null) {
                throw new IllegalArgumentException("operaton-bpm:" + operation.identifier()
                        + " does not support the option " + namesAndValues[i] + ": " + getEndpointUri());
            }
        }
    }

    public String getProcessDefinitionKey() {
        return processDefinitionKey;
    }

    public void setProcessDefinitionKey(String processDefinitionKey) {
        this.processDefinitionKey = processDefinitionKey;
    }

    public String getCopyBodyAsVariable() {
        return copyBodyAsVariable;
    }

    public void setCopyBodyAsVariable(String copyBodyAsVariable) {
        this.copyBodyAsVariable = copyBodyAsVariable;
    }

    public boolean isCopyHeaders() {
        return copyHeaders;
    }

    public void setCopyHeaders(boolean copyHeaders) {
        this.copyHeaders = copyHeaders;
    }

    public boolean isCopyProperties() {
        return copyProperties;
    }

    public void setCopyProperties(boolean copyProperties) {
        this.copyProperties = copyProperties;
    }

    public String getCopyVariablesToOutBody() {
        return copyVariablesToOutBody;
    }

    public void setCopyVariablesToOutBody(String copyVariablesToOutBody) {
        this.copyVariablesToOutBody = copyVariablesToOutBody;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getMessageName() {
        return messageName;
    }

    public void setMessageName(String messageName) {
        this.messageName = messageName;
    }

    public String getActivityId() {
        return activityId;
    }

    public void setActivityId(String activityId) {
        this.activityId = activityId;
    }

    public String getSignalName() {
        return signalName;
    }

    public void setSignalName(String signalName) {
        this.signalName = signalName;
    }

    public String getCorrelationKeyName() {
        return correlationKeyName;
    }

    public void setCorrelationKeyName(String correlationKeyName) {
        this.correlationKeyName = correlationKeyName;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public String getWorkerId() {
        return workerId;
    }

    public void setWorkerId(String workerId) {
        this.workerId = workerId;
    }

    public String getLockDuration() {
        return lockDuration;
    }

    public void setLockDuration(String lockDuration) {
        this.lockDuration = lockDuration;
    }

    public int getMaxTasksPerPoll() {
        return maxTasksPerPoll;
    }

    public void setMaxTasksPerPoll(int maxTasksPerPoll) {
        this.maxTasksPerPoll = maxTasksPerPoll;
    }

    public int getRetries() {
        return retries;
    }

    public void setRetries(int retries) {
        this.retries = retries;
    }

    public String getRetryTimeout() {
        return retryTimeout;
    }

    public void setRetryTimeout(String retryTimeout) {
        this.retryTimeout = retryTimeout;
    }

    public String getRetryTimeouts() {
        return retryTimeouts;
    }

    public void setRetryTimeouts(String retryTimeouts) {
        this.retryTimeouts = retryTimeouts;
    }

    public String getVariablesToFetch() {
        return variablesToFetch;
    }

    public void setVariablesToFetch(String variablesToFetch) {
        this.variablesToFetch = variablesToFetch;
    }

    public boolean isDeserializeVariables() {
        return deserializeVariables;
    }

    public void setDeserializeVariables(boolean deserializeVariables) {
        this.deserializeVariables = deserializeVariables;
    }

    public boolean isOnCompletion() {
        return onCompletion;
    }

    public void setOnCompletion(boolean onCompletion) {
        this.onCompletion = onCompletion;
    }

    public boolean isAsync() {
        return async;
    }

    public void setAsync(boolean async) {
        this.async = async;
    }
}
