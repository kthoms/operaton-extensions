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

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.persistence.entity.TenantManager;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/**
 * The API of the correlation inbox: store messages that must reach a process instance reliably, look at
 * them, and deal with the ones that did not arrive.
 *
 * <p>Every method runs in the engine's {@code REQUIRED} transaction: called inside a delegate, a Spring
 * transaction or any other running engine command it joins that transaction (the stored message commits
 * or rolls back with it), otherwise it runs in a transaction of its own. Instances are immutable and
 * thread-safe; create one per engine.
 *
 * <p>Needs the {@link CorrelationInboxPlugin} registered in the engine.
 */
public final class CorrelationInbox {

    private final CommandExecutor commands;
    private final CorrelationInboxJobHandler handler;
    private final InboxRepository repository;

    /**
     * Creates the API for an engine.
     *
     * @param engine an engine that has the {@link CorrelationInboxPlugin}
     * @throws IllegalStateException when the plugin is not registered in the engine
     */
    public CorrelationInbox(ProcessEngine engine) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                Objects.requireNonNull(engine, "engine").getProcessEngineConfiguration();
        JobHandler<?> registered = configuration.getJobHandlers().get(CorrelationInboxJobHandler.TYPE);
        if (!(registered instanceof CorrelationInboxJobHandler inboxHandler)) {
            throw new IllegalStateException("The engine '" + engine.getName()
                    + "' has no CorrelationInboxPlugin: register it in processEnginePlugins");
        }
        this.handler = inboxHandler;
        this.repository = inboxHandler.repository();
        this.commands = configuration.getCommandExecutorTxRequired();
    }

    /**
     * Stores the message and schedules its delivery. If an entry with the request's message id exists, it
     * is returned unchanged ({@link SubmitResult#duplicate()}) and nothing else happens.
     *
     * <p>Two transactions that submit the same new message id at the same time: one commits, the other
     * fails with a {@link CorrelationInboxException} (unique index); submitting again returns the entry.
     *
     * @throws CorrelationInboxException when the message id exists for a different message, or the
     *     database refuses the write
     */
    public SubmitResult submit(CorrelationRequest request) {
        Objects.requireNonNull(request, "request");
        return commands.execute(commandContext -> {
            requireMaySubmit(commandContext, request);
            Connection connection = connection(commandContext);
            Optional<InboxEntry> existing = repository.findByMessageId(connection, request.messageId());
            if (existing.isPresent()) {
                requireVisible(commandContext, existing.get());
                requireSameMessage(existing.get(), request);
                return new SubmitResult(existing.get(), true);
            }
            Instant now = ClockUtil.getCurrentTime().toInstant();
            Duration ttl =
                    request.ttl() != null ? request.ttl() : handler.settings().defaultTtl();
            String entryId = UUID.randomUUID().toString();
            String jobId = handler.schedule(commandContext, entryId, request.tenantId(), now);
            InboxEntry entry = new InboxEntry(
                    entryId,
                    1,
                    request.messageId(),
                    request.messageName(),
                    request.businessKey(),
                    request.tenantId(),
                    request.withoutTenant(),
                    request.correlationKeys(),
                    request.variables(),
                    InboxState.PENDING,
                    null,
                    0,
                    now,
                    ttl,
                    ttl == null ? null : now.plus(ttl),
                    now,
                    null,
                    null,
                    jobId,
                    null);
            repository.insert(connection, entry);
            return new SubmitResult(entry, false);
        });
    }

    /** The entry with the id, if it exists. */
    public Optional<InboxEntry> find(String id) {
        Objects.requireNonNull(id, "id");
        return commands.execute(commandContext -> repository
                .findById(connection(commandContext), id)
                .map(entry -> requireVisible(commandContext, entry)));
    }

    /** The entry of the idempotency id, if it exists. */
    public Optional<InboxEntry> findByMessageId(String messageId) {
        Objects.requireNonNull(messageId, "messageId");
        return commands.execute(commandContext -> repository
                .findByMessageId(connection(commandContext), messageId)
                .map(entry -> requireVisible(commandContext, entry)));
    }

    /** The entries matching the query, oldest first unless the query says otherwise. */
    public List<InboxEntry> list(InboxQuery query) {
        Objects.requireNonNull(query, "query");
        return commands.execute(
                commandContext -> repository.list(connection(commandContext), query, visibleTenants(commandContext)));
    }

    /** The number of entries matching the query's filters (limit and offset are ignored). */
    public long count(InboxQuery query) {
        Objects.requireNonNull(query, "query");
        return commands.execute(
                commandContext -> repository.count(connection(commandContext), query, visibleTenants(commandContext)));
    }

    /**
     * Gives a dead entry a fresh start: pending, zero attempts, a new delivery job due now, and (if it had a
     * time to live) a new expiry measured from now.
     *
     * @return the entry after the change
     * @throws CorrelationInboxException when the entry does not exist or is not dead
     */
    public InboxEntry retry(String id) {
        Objects.requireNonNull(id, "id");
        return commands.execute(commandContext -> {
            Connection connection = connection(commandContext);
            InboxEntry entry = require(commandContext, connection, id);
            if (entry.state() != InboxState.DEAD) {
                throw new CorrelationInboxException(
                        "Only dead entries can be retried; the entry " + id + " is " + entry.state());
            }
            Instant now = ClockUtil.getCurrentTime().toInstant();
            String jobId = handler.schedule(commandContext, entry.id(), entry.tenantId(), now);
            repository.update(
                    connection,
                    entry,
                    new InboxRepository.Change(
                            InboxState.PENDING,
                            null,
                            0,
                            entry.ttl() == null ? null : now.plus(entry.ttl()),
                            now,
                            null,
                            null,
                            jobId,
                            null));
            return require(commandContext, connection, id);
        });
    }

    /**
     * Deletes an entry. A pending entry is cancelled: its delivery job is deleted with it. A delivered
     * entry is the record that stops a re-sent message id from being delivered again: delete it only when
     * that no longer matters ({@link #deleteDeliveredBefore}).
     *
     * @throws CorrelationInboxException when the entry does not exist
     */
    public void delete(String id) {
        Objects.requireNonNull(id, "id");
        commands.execute(commandContext -> {
            Connection connection = connection(commandContext);
            InboxEntry entry = require(commandContext, connection, id);
            // the row first: deleting the job calls the handler's onDelete, which must find no pending entry
            repository.delete(connection, entry);
            if (entry.state() == InboxState.PENDING) {
                handler.cancel(commandContext, entry);
            }
            return null;
        });
    }

    /**
     * Deletes the delivered entries that were delivered before {@code before}: housekeeping, the table
     * would grow forever otherwise. A message id deleted this way is accepted as new again.
     *
     * @return the number of deleted entries
     */
    public int deleteDeliveredBefore(Instant before) {
        Objects.requireNonNull(before, "before");
        return commands.execute(commandContext ->
                repository.deleteDeliveredBefore(connection(commandContext), before, visibleTenants(commandContext)));
    }

    private InboxEntry require(CommandContext commandContext, Connection connection, String id) {
        return requireVisible(
                commandContext,
                repository
                        .findById(connection, id)
                        .orElseThrow(() -> new CorrelationInboxException(
                                "There is no correlation inbox entry with the id " + id)));
    }

    /**
     * The tenants the authenticated user may see, or null when the engine does not check tenants for this
     * command (no authentication, tenant check switched off, or an Operaton admin). Entries without a tenant
     * are visible to everybody, like tenant-less resources of the engine.
     */
    private static List<String> visibleTenants(CommandContext commandContext) {
        TenantManager tenants = commandContext.getTenantManager();
        if (!tenants.isTenantCheckEnabled()) {
            return null;
        }
        List<String> authenticated = commandContext.getAuthentication().getTenantIds();
        return authenticated == null ? List.of() : List.copyOf(authenticated);
    }

    private static InboxEntry requireVisible(CommandContext commandContext, InboxEntry entry) {
        if (entry.tenantId() != null && !commandContext.getTenantManager().isAuthenticatedTenant(entry.tenantId())) {
            throw new CorrelationInboxException("The inbox entry " + entry.id() + " belongs to the tenant '"
                    + entry.tenantId() + "', which the authenticated user may not access");
        }
        return entry;
    }

    /**
     * With the engine's tenant check on for the authenticated user, a request must name a tenant of that
     * user or {@code withoutTenantId()}: a tenant-less request would be delivered to any tenant, by a job
     * that runs without a user.
     */
    private static void requireMaySubmit(CommandContext commandContext, CorrelationRequest request) {
        TenantManager tenants = commandContext.getTenantManager();
        if (!tenants.isTenantCheckEnabled()) {
            return;
        }
        if (request.tenantId() == null && !request.withoutTenant()) {
            throw new CorrelationInboxException("The message id '" + request.messageId() + "' names no tenant:"
                    + " with the tenant check on, a request must use tenantId(...) of a tenant of the authenticated"
                    + " user or withoutTenantId()");
        }
        if (request.tenantId() != null && !tenants.isAuthenticatedTenant(request.tenantId())) {
            throw new CorrelationInboxException("The message id '" + request.messageId() + "' is for the tenant '"
                    + request.tenantId() + "', which the authenticated user may not access");
        }
    }

    private static void requireSameMessage(InboxEntry existing, CorrelationRequest request) {
        boolean same = existing.messageName().equals(request.messageName())
                && Objects.equals(existing.businessKey(), request.businessKey())
                && Objects.equals(existing.tenantId(), request.tenantId())
                && existing.withoutTenant() == request.withoutTenant()
                && existing.correlationKeys().equals(request.correlationKeys())
                && existing.variables().equals(request.variables());
        if (!same) {
            throw new CorrelationInboxException("The message id '" + request.messageId() + "' was already submitted"
                    + " for a different message (entry " + existing.id() + ", message '" + existing.messageName()
                    + "'): a message id identifies exactly one message");
        }
    }

    private Connection connection(CommandContext commandContext) {
        return handler.connection(commandContext);
    }
}
