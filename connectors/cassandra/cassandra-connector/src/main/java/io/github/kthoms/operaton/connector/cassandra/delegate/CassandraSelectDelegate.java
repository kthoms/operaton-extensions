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
package io.github.kthoms.operaton.connector.cassandra.delegate;

import io.github.kthoms.operaton.connector.cassandra.CassandraOperation;

/**
 * Java delegate alternative to the {@code cassandra-select} connector. Fields: {@code connection}, {@code statement} (required), {@code parameters}, {@code values}, {@code consistencyLevel}, {@code timeout}, {@code maxRows}, {@code paged}, {@code pagingState}, {@code resultFormat}, {@code allowEmpty}, {@code emptyResultErrorCode}; outputs {@code resultVariable} (required), {@code countVariable}, {@code hasMoreVariable}, {@code pagingStateVariable}. Same semantics as the connector inputs; see
 * {@link AbstractCassandraDelegate} for the output variable fields and the rules for the statement.
 */
public class CassandraSelectDelegate extends AbstractCassandraDelegate {

    public CassandraSelectDelegate() {
        super(CassandraOperation.SELECT);
    }
}
