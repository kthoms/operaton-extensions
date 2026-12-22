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

import java.sql.Connection;
import java.util.Date;
import java.util.Optional;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The guard logic shared by the start listener and the key tracker: claiming a key for an instance, and moving or
 * releasing an instance's row when its definition key or business key changed. Every method runs in the running
 * engine command and writes on its connection. Immutable and thread-safe.
 */
final class Guard {

    private static final Logger LOG = LoggerFactory.getLogger(Guard.class);

    private final StartRules rules;
    private final GuardRepository repository;
    private final boolean allowUntrackedKeyChanges;

    Guard(StartRules rules, GuardRepository repository, boolean allowUntrackedKeyChanges) {
        this.rules = rules;
        this.repository = repository;
        this.allowUntrackedKeyChanges = allowUntrackedKeyChanges;
    }

    StartRules rules() {
        return rules;
    }

    GuardRepository repository() {
        return repository;
    }

    boolean allowUntrackedKeyChanges() {
        return allowUntrackedKeyChanges;
    }

    /**
     * Claims the key for the instance. Reads the row of the key first: a row whose instance still holds the key is a
     * duplicate; a row whose instance no longer exists, or was migrated or changed its business key, is stale and
     * deleted. Then it inserts the row: of two transactions that insert one key, the second waits for the first and
     * fails when it commits. With a finished window, the history is read after the insert.
     *
     * @param ownStart the claim is the start of the running command itself (not a call activity, not a key change)
     * @throws DuplicateProcessInstanceException when another instance holds the key
     */
    void claim(CommandContext commandContext, GuardKey key, String instanceId, StartRule rule, boolean ownStart) {
        Connection connection = EngineAccess.connection(commandContext);
        Optional<GuardRepository.Row> row = repository.find(connection, key);
        if (row.isPresent()) {
            String holder = row.get().processInstanceId();
            if (EngineAccess.holds(commandContext, holder, key)) {
                throw duplicate(key, holder, false, ownStart);
            }
            if (repository.deleteStale(connection, key, holder) == 1) {
                LOG.warn(
                        "Removed the stale guard row of {}: its process instance {} no longer holds the key (it"
                                + " ended, was migrated or changed its business key without the plugin seeing it,"
                                + " for example on an engine without the plugin)",
                        key,
                        holder);
            } else {
                LOG.debug("The guard row of {} was removed concurrently when {} ended", key, holder);
            }
        }
        Date now = EngineAccess.now();
        if (!repository.insert(connection, key, instanceId, now)) {
            throw duplicate(key, null, false, ownStart);
        }
        if (rule.finishedWindow() != null) {
            HistoryRequirement.check(commandContext.getProcessEngineConfiguration(), rule);
            Date since = new Date(now.getTime() - rule.finishedWindow().toMillis());
            Optional<String> ended = repository.findEndedSince(connection, key, since, instanceId);
            if (ended.isPresent()) {
                throw duplicate(key, ended.get(), true, ownStart);
            }
        }
        LOG.debug("Guarded process instance {} for {}", instanceId, key);
    }

    /**
     * Brings the row of a running instance in line with its current definition key, business key and tenant, after
     * a migration or a business key change: the old row is released, the new key (if guarded) is claimed.
     *
     * @throws DuplicateProcessInstanceException when another instance holds the new key; the migration or the change
     *     of the business key then fails
     */
    void reconcile(CommandContext commandContext, String instanceId) {
        Optional<EngineAccess.RunningInstance> instance = EngineAccess.runningInstance(commandContext, instanceId);
        if (instance.isEmpty()) {
            return;
        }
        EngineAccess.RunningInstance current = instance.get();
        Optional<StartRule> rule = rules.match(current.processDefinitionKey());
        Optional<GuardKey> wanted = rule.isPresent()
                        && current.businessKey() != null
                        && !current.businessKey().isEmpty()
                ? Optional.of(new GuardKey(current.processDefinitionKey(), current.businessKey(), current.tenantId()))
                : Optional.empty();
        Connection connection = EngineAccess.connection(commandContext);
        Optional<GuardKey> held = repository.findByInstance(connection, instanceId);
        if (held.equals(wanted)) {
            return;
        }
        if (held.isPresent()) {
            repository.deleteByInstance(connection, instanceId);
            LOG.debug("Process instance {} released {}", instanceId, held.get());
        }
        if (wanted.isPresent()) {
            claim(commandContext, wanted.get(), instanceId, rule.get(), false);
        }
    }

    /** Deletes the row of an instance that ends. */
    void release(CommandContext commandContext, String instanceId) {
        int removed = repository.deleteByInstance(EngineAccess.connection(commandContext), instanceId);
        LOG.debug("Process instance {} ended: {} guard row(s) removed", instanceId, removed);
    }

    private static DuplicateProcessInstanceException duplicate(
            GuardKey key, String existingId, boolean ended, boolean ownStart) {
        DuplicateProcessInstanceException e = new DuplicateProcessInstanceException(
                key.processDefinitionKey(), key.businessKey(), key.tenantId(), existingId, ended);
        if (ownStart) {
            // only the start of the running command itself can be answered with the existing instance
            // (DuplicateStartInterceptor compares the command)
            e.refusedBy(EngineAccess.currentCommand());
        }
        LOG.debug("Refused: {}", e.getMessage());
        return e;
    }
}
