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

import java.util.HashMap;
import java.util.Map;
import org.operaton.connect.spi.ConnectorRequest;

/**
 * Request of a {@code cassandra-*} connector: a map of input parameters, see
 * {@link io.github.kthoms.operaton.connector.cassandra.CassandraParameters}. Not thread-safe; one request per call.
 */
public class CassandraRequest implements ConnectorRequest<CassandraResponse> {

    private final CassandraConnector connector;
    private Map<String, Object> parameters = new HashMap<>();

    CassandraRequest(CassandraConnector connector) {
        this.connector = connector;
    }

    @Override
    public void setRequestParameters(Map<String, Object> requestParameters) {
        this.parameters = new HashMap<>(requestParameters);
    }

    @Override
    public void setRequestParameter(String name, Object value) {
        parameters.put(name, value);
    }

    @Override
    public Map<String, Object> getRequestParameters() {
        return parameters;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <V> V getRequestParameter(String name) {
        return (V) parameters.get(name);
    }

    @Override
    public CassandraResponse execute() {
        return connector.execute(this);
    }
}
