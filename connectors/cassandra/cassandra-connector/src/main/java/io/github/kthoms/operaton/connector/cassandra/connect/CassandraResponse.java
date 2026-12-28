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

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of a {@code cassandra-*} connector. The output parameters depend on the operation, see
 * {@link io.github.kthoms.operaton.connector.cassandra.CassandraOperation#outputs()}.
 */
public class CassandraResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    CassandraResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
