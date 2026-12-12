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
package io.github.kthoms.operaton.connector.nats.connector;

import io.github.kthoms.operaton.connector.nats.internal.LongText;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryMode;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Service task delegate that publishes a message; the alternative to the {@code nats-publish} connector with the
 * same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${natsPublish}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="subject">orders.created</operaton:inputParameter>
 *     <operaton:inputParameter name="jetStream">true</operaton:inputParameter>
 *     <operaton:inputParameter name="body">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * For {@code deliveryMode = IMMEDIATE} the activity gets the local variable {@code natsConfirmed} and, for a
 * JetStream publish, {@code natsStream}, {@code natsSequence} and {@code natsDuplicate}. See {@link PublishAction}
 * for the parameters.
 *
 * <p>The only text the delegate writes is {@code natsStream}, the name of the stream that stored the message: it
 * passes through {@link LongText}, so with a {@code string-variable-limit} below the longest stream name (255
 * characters) the name is stored as a JSON object value, which needs Spin JSON in the engine. A JetStream publish
 * that waits for the acknowledgement is refused before the call when the limit is that low and the engine has no
 * JSON serializer, because a failure to store the name after the message was stored would make every job retry
 * publish it again. Thread-safe: immutable apart from the thread-safe servers.
 */
public class NatsPublishDelegate implements JavaDelegate {

    /**
     * The longest text a publish returns: the name of a stream, at most 255 characters
     * (JSMaxNameLen, https://github.com/nats-io/nats-server/blob/main/server/jetstream_api.go).
     */
    private static final int LONGEST_STREAM_NAME = 255;

    private final NatsServers servers;
    private final int stringVariableLimit;

    /** A delegate with the default {@code string-variable-limit} of 2000. */
    public NatsPublishDelegate(NatsServers servers) {
        this(servers, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000: 2000 is the width of the
     *     engine's text column on Oracle, 4000 on the other databases; longer text is stored as a JSON object value
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public NatsPublishDelegate(NatsServers servers, int stringVariableLimit) {
        this.servers = Objects.requireNonNull(servers, "servers");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PublishAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (LONGEST_STREAM_NAME > stringVariableLimit
                && PublishAction.bool(PublishAction.JET_STREAM, parameters.get(PublishAction.JET_STREAM), false)
                && PublishAction.deliveryMode(parameters.get(PublishAction.DELIVERY_MODE)) == DeliveryMode.IMMEDIATE) {
            LongText.requireStorable(
                    configuration,
                    NatsPublishConnector.ID,
                    "the result holds the name of a stream of up to " + LONGEST_STREAM_NAME
                            + " characters and the string-variable-limit is only " + stringVariableLimit,
                    LONGEST_STREAM_NAME);
        }
        PublishAction.Outcome outcome = PublishAction.execute(servers, parameters, execution);
        if (outcome.confirmed()) {
            execution.setVariableLocal("natsConfirmed", true);
            if (outcome.result().jetStream()) {
                execution.setVariableLocal(
                        "natsStream", LongText.value(outcome.result().stream(), stringVariableLimit, configuration));
                execution.setVariableLocal("natsSequence", outcome.result().sequence());
                execution.setVariableLocal("natsDuplicate", outcome.result().duplicate());
            }
        }
    }
}
