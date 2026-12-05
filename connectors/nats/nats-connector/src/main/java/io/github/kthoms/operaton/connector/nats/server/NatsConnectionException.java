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
package io.github.kthoms.operaton.connector.nats.server;

/**
 * The connection to a NATS server could not be opened (unreachable, credentials rejected) or is not usable.
 * {@link #isFatal()} tells a failure that retrying does not fix (rejected credentials) from one that may pass.
 */
public class NatsConnectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean fatal;

    public NatsConnectionException(String message, Throwable cause, boolean fatal) {
        super(message, cause);
        this.fatal = fatal;
    }

    /** Whether retrying cannot help: the server rejected the credentials. */
    public boolean isFatal() {
        return fatal;
    }
}
