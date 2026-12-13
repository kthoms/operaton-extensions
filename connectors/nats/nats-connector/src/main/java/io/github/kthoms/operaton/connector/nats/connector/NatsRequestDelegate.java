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
import io.github.kthoms.operaton.connector.nats.publisher.ReplyMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Service task delegate for request/reply; the alternative to the {@code nats-request} connector with the same
 * parameters as input parameters of the service task. The reply is written to the local variables of the activity:
 * {@code natsReplyBody}, {@code natsReplyHeaders} and {@code natsReplySubject}; map them to process variables with
 * output parameters. See {@link RequestAction} for the parameters.
 *
 * <p>Every text the delegate writes passes through {@link LongText}: a text longer than the
 * {@code string-variable-limit} (default 2000: the engine stores a string variable in at most 2000 characters on
 * Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the same
 * {@code String}; that needs Spin JSON in the engine. The length of a reply is not known before the request is sent
 * (the server only bounds it by its maximum payload, 1 MB by default), and a failure to store it after the request
 * was sent would make every job retry send the request again (see {@link RequestAction}), so the delegate refuses
 * before the send when the engine has no JSON serializer, the reply is read as text ({@code replyFormat}
 * {@code TEXT}) and {@code maxReplyBytes} (default 10 MiB) is larger than the limit. Remedies: add Spin JSON, use
 * {@code replyFormat} {@code BYTES}, or set {@code maxReplyBytes} to at most the limit. Thread-safe: immutable apart
 * from the thread-safe servers.
 */
public class NatsRequestDelegate implements JavaDelegate {

    private final NatsServers servers;
    private final int stringVariableLimit;

    /** A delegate with the default {@code string-variable-limit} of 2000. */
    public NatsRequestDelegate(NatsServers servers) {
        this(servers, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000: 2000 is the width of the
     *     engine's text column on Oracle, 4000 on the other databases; longer text is stored as a JSON object value
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public NatsRequestDelegate(NatsServers servers, int stringVariableLimit) {
        this.servers = Objects.requireNonNull(servers, "servers");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : RequestAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        long maxReplyBytes = RequestAction.maxReplyBytes(parameters);
        if (RequestAction.isTextReply(parameters) && maxReplyBytes > stringVariableLimit) {
            LongText.requireStorable(
                    configuration,
                    NatsRequestConnector.ID,
                    "a text reply may have up to " + maxReplyBytes + " bytes (maxReplyBytes) and the"
                            + " string-variable-limit is only " + stringVariableLimit
                            + "; setting replyFormat to BYTES or maxReplyBytes to at most " + stringVariableLimit
                            + " also avoids it",
                    (int) Math.min(maxReplyBytes, Integer.MAX_VALUE));
        }
        ReplyMessage reply =
                RequestAction.execute(servers, parameters, execution).reply();
        execution.setVariableLocal("natsReplyBody", LongText.value(reply.body(), stringVariableLimit, configuration));
        execution.setVariableLocal("natsReplyHeaders", reply.headers());
        execution.setVariableLocal(
                "natsReplySubject", LongText.value(reply.subject(), stringVariableLimit, configuration));
    }
}
