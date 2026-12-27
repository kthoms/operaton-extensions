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
package io.github.kthoms.operaton.connector.cassandra.connect;

import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorException;
import io.github.kthoms.operaton.connector.cassandra.CassandraOperation;
import io.github.kthoms.operaton.connector.cassandra.CassandraOperations;
import io.github.kthoms.operaton.connector.cassandra.CassandraParameters;
import io.github.kthoms.operaton.connector.cassandra.internal.RedactedCause;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * A {@code cassandra-*} connector: one instance per {@link CassandraOperation}. Inputs and outputs are documented in the
 * README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link io.github.kthoms.operaton.connector.cassandra.CassandraConnectors}.
 */
public class CassandraConnector extends AbstractConnector<CassandraRequest, CassandraResponse> {

    private final CassandraOperation operation;

    public CassandraConnector(CassandraOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public CassandraRequest createRequest() {
        return new CassandraRequest(this);
    }

    @Override
    public CassandraResponse execute(CassandraRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (CassandraResponse) new CassandraCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // a request interceptor's checked exception: its message may quote a value, so only its kind is shown
            throw new CassandraConnectorException(
                    "Connector " + operation.connectorId() + " failed ("
                            + e.getClass().getSimpleName() + ")",
                    RedactedCause.of(e));
        }
    }

    private CassandraResponse run(CassandraRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        Map<String, Object> named = CassandraParameters.namedValues(inputs);
        Map<String, Object> outputs =
                CassandraOperations.current().execute(operation, inputs, CassandraParameters.Lookup.of(named));
        return new CassandraResponse(outputs);
    }
}
