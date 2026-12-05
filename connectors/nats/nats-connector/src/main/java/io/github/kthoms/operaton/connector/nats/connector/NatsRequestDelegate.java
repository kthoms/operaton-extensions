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

import io.github.kthoms.operaton.connector.nats.publisher.ReplyMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate for request/reply; the alternative to the {@code nats-request} connector with the same
 * parameters as input parameters of the service task. The reply is written to the local variables of the activity:
 * {@code natsReplyBody}, {@code natsReplyHeaders} and {@code natsReplySubject}; map them to process variables with
 * output parameters. See {@link RequestAction} for the parameters. Thread-safe: immutable apart from the thread-safe
 * servers.
 */
public class NatsRequestDelegate implements JavaDelegate {

    private final NatsServers servers;

    public NatsRequestDelegate(NatsServers servers) {
        this.servers = Objects.requireNonNull(servers, "servers");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : RequestAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ReplyMessage reply =
                RequestAction.execute(servers, parameters, execution).reply();
        execution.setVariableLocal("natsReplyBody", reply.body());
        execution.setVariableLocal("natsReplyHeaders", reply.headers());
        execution.setVariableLocal("natsReplySubject", reply.subject());
    }
}
