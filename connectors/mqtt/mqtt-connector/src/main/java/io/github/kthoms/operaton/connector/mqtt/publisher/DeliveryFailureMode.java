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
package io.github.kthoms.operaton.connector.mqtt.publisher;

/** What to do when an after-commit publish fails. */
public enum DeliveryFailureMode {
    /** Log at ERROR and continue: the committed process state is not affected. */
    LOG,
    /** Log at ERROR and throw to the caller of the engine command although the transaction is committed. */
    THROW;

    public DeliveryFailureHandler handler() {
        return this == THROW ? DeliveryFailureHandler.throwing() : DeliveryFailureHandler.logging();
    }
}
