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
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.io.Serial;
import org.operaton.bpm.engine.ProcessEngineException;

/**
 * The inbox could not do what was asked: a request is invalid, the table is missing, a statement failed,
 * an entry is in the wrong state. It is a {@link ProcessEngineException}, so inside a command it rolls the
 * transaction back like any other engine failure.
 */
public class CorrelationInboxException extends ProcessEngineException {

    @Serial
    private static final long serialVersionUID = 1L;

    public CorrelationInboxException(String message) {
        super(message);
    }

    public CorrelationInboxException(String message, Throwable cause) {
        super(message, cause);
    }
}
