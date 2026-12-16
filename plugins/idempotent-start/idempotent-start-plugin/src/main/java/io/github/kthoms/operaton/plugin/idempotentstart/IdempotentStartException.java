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
package io.github.kthoms.operaton.plugin.idempotentstart;

import org.operaton.bpm.engine.ProcessEngineException;

/**
 * A failure of the plugin itself: its table is missing or cannot be read or written, the database is not
 * supported, or the engine configuration does not allow a configured rule. Not a duplicate: that is {@link
 * DuplicateProcessInstanceException}.
 */
public class IdempotentStartException extends ProcessEngineException {

    private static final long serialVersionUID = 1L;

    public IdempotentStartException(String message) {
        super(message);
    }

    public IdempotentStartException(String message, Throwable cause) {
        super(message, cause);
    }
}
