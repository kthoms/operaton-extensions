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

import io.github.kthoms.operaton.connector.mongodb.MongoOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code mongodb-*} connectors with the Operaton Connect {@code ServiceLoader}. */
public final class MongoConnectorProviders {

    private MongoConnectorProviders() {}

    abstract static class Base implements ConnectorProvider {
        private final MongoOperation operation;

        Base(MongoOperation operation) {
            this.operation = operation;
        }

        @Override
        public String getConnectorId() {
            return operation.connectorId();
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new MongoConnector(operation);
        }
    }

    public static class Find extends Base {
        public Find() {
            super(MongoOperation.FIND);
        }
    }

    public static class Insert extends Base {
        public Insert() {
            super(MongoOperation.INSERT);
        }
    }

    public static class Update extends Base {
        public Update() {
            super(MongoOperation.UPDATE);
        }
    }

    public static class Delete extends Base {
        public Delete() {
            super(MongoOperation.DELETE);
        }
    }

    public static class Aggregate extends Base {
        public Aggregate() {
            super(MongoOperation.AGGREGATE);
        }
    }

    public static class Count extends Base {
        public Count() {
            super(MongoOperation.COUNT);
        }
    }
}
