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
/**
 * Idempotent process start for Operaton: a second start of a guarded process definition with the business key
 * of an instance that already runs (or ended within a configured window) is rejected with a {@link
 * io.github.kthoms.operaton.plugin.idempotentstart.DuplicateProcessInstanceException}, or answered with the
 * existing instance ({@link io.github.kthoms.operaton.plugin.idempotentstart.ExistingProcessInstance}).
 *
 * <p>Register {@link io.github.kthoms.operaton.plugin.idempotentstart.IdempotentStartPlugin} in the engine
 * configuration and configure one {@link io.github.kthoms.operaton.plugin.idempotentstart.StartRule} per
 * definition key pattern. Uniqueness is enforced by a primary key in a table of the engine database that the
 * plugin writes in the transaction of the start, so concurrent starts cannot both succeed.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;
