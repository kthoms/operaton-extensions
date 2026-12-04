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
package io.github.kthoms.operaton.connector.mongodb;

/**
 * A MongoDB connector call or its configuration failed. The message names the connection and the operation, never the
 * connection string, credentials or document contents.
 */
public class MongoConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MongoConnectorException(String message) {
        super(message);
    }

    public MongoConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
