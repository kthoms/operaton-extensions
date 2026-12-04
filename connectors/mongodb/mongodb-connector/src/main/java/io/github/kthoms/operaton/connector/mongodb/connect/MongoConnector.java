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
package io.github.kthoms.operaton.connector.mongodb.connect;

import io.github.kthoms.operaton.connector.mongodb.MongoConnectorException;
import io.github.kthoms.operaton.connector.mongodb.MongoOperation;
import io.github.kthoms.operaton.connector.mongodb.MongoOperations;
import io.github.kthoms.operaton.connector.mongodb.MongoParameters;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * A {@code mongodb-*} connector: one instance per {@link MongoOperation}. Inputs and outputs are documented in the
 * README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link io.github.kthoms.operaton.connector.mongodb.MongoConnectors}.
 */
public class MongoConnector extends AbstractConnector<MongoRequest, MongoResponse> {

    private final MongoOperation operation;

    public MongoConnector(MongoOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public MongoRequest createRequest() {
        return new MongoRequest(this);
    }

    @Override
    public MongoResponse execute(MongoRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (MongoResponse) new MongoCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new MongoConnectorException("Connector " + operation.connectorId() + " failed: " + e.getMessage(), e);
        }
    }

    private MongoResponse run(MongoRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        Map<String, Object> placeholders = MongoParameters.placeholderValues(inputs);
        Map<String, Object> outputs =
                MongoOperations.current().execute(operation, inputs, MongoParameters.resolver(placeholders));
        return new MongoResponse(outputs);
    }
}
