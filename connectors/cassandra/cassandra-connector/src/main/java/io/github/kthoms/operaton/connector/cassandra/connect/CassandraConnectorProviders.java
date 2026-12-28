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

import io.github.kthoms.operaton.connector.cassandra.CassandraOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code cassandra-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class CassandraConnectorProviders {

    private CassandraConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final CassandraOperation operation;

        Base(CassandraOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new CassandraConnector(operation);
        }
    }

    /** Provider of {@code cassandra-execute}. */
    public static class Execute extends Base {
        public Execute() {
            super(CassandraOperation.EXECUTE);
        }
    }

    /** Provider of {@code cassandra-select}. */
    public static class Select extends Base {
        public Select() {
            super(CassandraOperation.SELECT);
        }
    }

    /** Provider of {@code cassandra-lwt}. */
    public static class Lwt extends Base {
        public Lwt() {
            super(CassandraOperation.LWT);
        }
    }

    /** Provider of {@code cassandra-batch}. */
    public static class Batch extends Base {
        public Batch() {
            super(CassandraOperation.BATCH);
        }
    }
}
