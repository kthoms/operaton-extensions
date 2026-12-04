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
package io.github.kthoms.operaton.connector.nats.publisher;

/** When a message of a {@code nats-publish} is sent. */
public enum DeliveryMode {
    /** After the engine transaction committed; nothing is sent when it rolls back. The default. */
    AFTER_COMMIT,
    /** At once, inside the engine transaction; a rollback does not recall the message, but a failure fails the task. */
    IMMEDIATE
}
