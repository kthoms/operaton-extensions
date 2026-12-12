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
import java.time.Instant;
import java.util.Date;
import java.util.Objects;
import java.util.Optional;
import org.apache.ibatis.session.SqlSession;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.persistence.entity.MessageEntity;
import org.operaton.bpm.engine.impl.runtime.CorrelationHandlerResult;
import org.operaton.bpm.engine.impl.runtime.CorrelationSet;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.operaton.bpm.engine.runtime.MessageCorrelationResultType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The job handler that delivers one inbox entry per job. One attempt runs in the job's transaction:
 *
 * <ul>
 *   <li>no match: the entry's attempt counter grows and a new job is scheduled with backoff (or the entry
 *       dies when the attempts or the time to live are used up);
 *   <li>more than one match: the entry dies (ambiguous), it is never delivered to a guess;
 *   <li>exactly one match: the message is correlated and the entry is delivered, in the same transaction;
 *   <li>any other failure (a service task of the receiving process that throws, a database error) is not
 *       caught: the transaction rolls back, the engine retries the job and raises an incident when the
 *       retries are gone.
 * </ul>
 *
 * Several nodes and threads can run it concurrently: a job is locked by one executor, and the entry's
 * revision makes the second of two racing attempts fail with an {@code OptimisticLockingException}, which
 * rolls it back completely. Stateless apart from its immutable settings.
 */
final class CorrelationInboxJobHandler implements JobHandler<InboxJobConfiguration> {

    static final String TYPE = "correlation-inbox";

    private static final Logger LOG = LoggerFactory.getLogger(CorrelationInboxJobHandler.class);

    private final InboxSettings settings;
    private final InboxRepository repository;

    CorrelationInboxJobHandler(InboxSettings settings) {
        this.settings = settings;
        this.repository = new InboxRepository(settings.table());
    }

    InboxSettings settings() {
        return settings;
    }

    InboxRepository repository() {
        return repository;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public InboxJobConfiguration newConfiguration(String canonicalString) {
        return new InboxJobConfiguration(canonicalString);
    }

    @Override
    public void execute(
            InboxJobConfiguration configuration,
            ExecutionEntity execution,
            CommandContext commandContext,
            String tenantId) {
        Connection connection = connection(commandContext);
        InboxEntry found = repository
                .findById(connection, configuration.entryId())
                .orElseThrow(() -> new CorrelationInboxException("The correlation inbox entry "
                        + configuration.entryId() + " of this job does not exist; it was deleted while its job was"
                        + " still scheduled"));
        if (found.state() != InboxState.PENDING) {
            LOG.debug("The inbox entry {} is already {}, the job has nothing to do", found.id(), found.state());
            return;
        }
        // from here on this transaction owns the entry; a racing transaction fails right here
        InboxEntry entry = repository.claim(connection, found);

        Instant now = ClockUtil.getCurrentTime().toInstant();
        if (entry.expiresAt() != null && !now.isBefore(entry.expiresAt())) {
            die(
                    connection,
                    entry,
                    DeadReason.EXPIRED,
                    "No process instance waited for the message before " + entry.expiresAt() + " (time to live "
                            + entry.ttl() + ")");
            return;
        }

        RuntimeService runtimeService =
                commandContext.getProcessEngineConfiguration().getRuntimeService();
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(entry.messageName());
        if (entry.businessKey() != null) {
            builder.processInstanceBusinessKey(entry.businessKey());
        }
        entry.correlationKeys().forEach(builder::processInstanceVariableEquals);
        if (entry.tenantId() != null) {
            builder.tenantId(entry.tenantId());
        } else if (entry.withoutTenant()) {
            builder.withoutTenantId();
        }
        builder.setVariables(entry.variables());
        // Correlation keys name the process instance that must receive the message. The engine's fallback to a message
        // start event of the same name (DefaultCorrelationHandler: no execution matched, not executionsOnly) ignores
        // them, so a keyed message that arrives before its instance waits would start a NEW instance instead of
        // waiting for the right one. A message without keys (or with only a business key) may start an instance: that
        // is the documented message-start-event delivery.
        boolean waitingExecutionsOnly = !entry.correlationKeys().isEmpty();
        if (waitingExecutionsOnly) {
            executionsOnly(builder);
        }

        CorrelationHandlerResult match;
        try {
            // like CorrelateMessageCmd, match without the authorization of the user who runs the job
            // (a synchronous job execution through the REST API or ManagementService.executeJob)
            match = commandContext.runWithoutAuthorization(() -> commandContext
                    .getProcessEngineConfiguration()
                    .getCorrelationHandler()
                    .correlateMessage(
                            commandContext, entry.messageName(), new CorrelationSet((MessageCorrelationBuilderImpl)
                                    builder)));
        } catch (MismatchingMessageCorrelationException ambiguous) {
            // The correlation handler returns null for "no match" and throws only when more than one matches.
            LOG.error(
                    "The inbox entry {} (message '{}', message id {}) is ambiguous and is not delivered: {}",
                    entry.id(),
                    entry.messageName(),
                    entry.messageId(),
                    ambiguous.getMessage());
            die(connection, entry, DeadReason.AMBIGUOUS, ambiguous.getMessage());
            return;
        }

        if (match == null) {
            noMatch(commandContext, connection, entry, now, waitingExecutionsOnly);
            return;
        }

        MessageCorrelationResult result = builder.correlateWithResult();
        String processInstanceId = result.getResultType() == MessageCorrelationResultType.Execution
                ? result.getExecution().getProcessInstanceId()
                : result.getProcessInstance().getId();
        repository.update(
                connection,
                entry,
                new InboxRepository.Change(
                        InboxState.DELIVERED,
                        null,
                        entry.attempts() + 1,
                        entry.expiresAt(),
                        null,
                        now,
                        processInstanceId,
                        null,
                        null));
        LOG.debug(
                "Delivered the inbox entry {} (message '{}') to the process instance {} after {} attempt(s)",
                entry.id(),
                entry.messageName(),
                processInstanceId,
                entry.attempts() + 1);
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has it on every supported minor (2.0, 2.1, 2.2; the engine tests of each minor cover it).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new CorrelationInboxException(
                    "The engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which entries with correlation keys need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }

    private void noMatch(
            CommandContext commandContext,
            Connection connection,
            InboxEntry entry,
            Instant now,
            boolean waitingExecutionsOnly) {
        int attempts = entry.attempts() + 1;
        String reason = (waitingExecutionsOnly
                        ? "No process instance waiting for the message matched the correlation keys"
                        : "No process instance or message start event matched the message")
                + " (attempt " + attempts + ")";
        if (attempts >= settings.maxAttempts()) {
            LOG.error(
                    "The inbox entry {} (message '{}', message id {}) found no match in {} attempts and is dead",
                    entry.id(),
                    entry.messageName(),
                    entry.messageId(),
                    attempts);
            repository.update(
                    connection,
                    entry,
                    new InboxRepository.Change(
                            InboxState.DEAD,
                            DeadReason.MAX_ATTEMPTS,
                            attempts,
                            entry.expiresAt(),
                            null,
                            null,
                            null,
                            null,
                            reason));
            return;
        }
        Instant next = now.plus(settings.delayAfter(attempts));
        if (entry.expiresAt() != null && next.isAfter(entry.expiresAt())) {
            next = entry.expiresAt();
        }
        String jobId = schedule(commandContext, entry.id(), entry.tenantId(), next);
        repository.update(
                connection,
                entry,
                new InboxRepository.Change(
                        InboxState.PENDING, null, attempts, entry.expiresAt(), next, null, null, jobId, reason));
        LOG.debug(
                "The inbox entry {} (message '{}') found no match, attempt {} of {}, next attempt at {}",
                entry.id(),
                entry.messageName(),
                attempts,
                settings.maxAttempts(),
                next);
    }

    private void die(Connection connection, InboxEntry entry, DeadReason reason, String error) {
        if (reason == DeadReason.EXPIRED) {
            LOG.warn(
                    "The inbox entry {} (message '{}', message id {}) expired after {} attempt(s)",
                    entry.id(),
                    entry.messageName(),
                    entry.messageId(),
                    entry.attempts());
        }
        repository.update(
                connection,
                entry,
                new InboxRepository.Change(
                        InboxState.DEAD, reason, entry.attempts(), entry.expiresAt(), null, null, null, null, error));
    }

    /**
     * Creates the job that delivers the entry at {@code dueAt}, in the running command; returns its id.
     * Not exclusive: delivery is guarded by the entry's revision, and exclusive jobs without a process
     * instance would only queue behind each other.
     */
    String schedule(CommandContext commandContext, String entryId, String tenantId, Instant dueAt) {
        MessageEntity job = new MessageEntity();
        job.setJobHandlerType(TYPE);
        job.setJobHandlerConfiguration(new InboxJobConfiguration(entryId));
        job.setDuedate(Date.from(dueAt));
        job.setExclusive(false);
        job.setRetries(settings.jobRetries());
        job.setTenantId(tenantId);
        commandContext.getJobManager().send(job);
        if (job.getId() == null) {
            throw new CorrelationInboxException(
                    "The engine did not assign an id to the delivery job of the entry " + entryId);
        }
        return job.getId();
    }

    /**
     * Removes the delivery job of a pending entry, when an operator deletes the entry. A job that is
     * already gone (deleted by hand without this handler's {@code onDelete}, for example with SQL) is
     * logged at WARN and does not stop the entry from being deleted.
     */
    void cancel(CommandContext commandContext, InboxEntry entry) {
        if (entry.jobId() == null) {
            return;
        }
        JobEntity job = commandContext.getJobManager().findJobById(entry.jobId());
        if (job == null) {
            LOG.warn(
                    "The delivery job {} of the pending inbox entry {} does not exist; deleting the entry anyway",
                    entry.jobId(),
                    entry.id());
            return;
        }
        job.delete();
    }

    /**
     * Called by the engine whenever a job of this type is deleted. When an operator deletes the delivery
     * job of a pending entry (Cockpit, {@code ManagementService.deleteJob}), no job would ever deliver the
     * entry again or check its time to live: it becomes dead with {@link DeadReason#JOB_DELETED}, and
     * {@link CorrelationInbox#retry} can give it a new job. The deletion of the job that is just running
     * (after its execution) and the deletion that {@link CorrelationInbox#delete} causes after it removed
     * the entry are not touched.
     */
    @Override
    public void onDelete(InboxJobConfiguration configuration, JobEntity job) {
        CommandContext commandContext = Context.getCommandContext();
        if (commandContext == null) {
            throw new CorrelationInboxException("The job " + job.getId() + " of the inbox entry "
                    + configuration.entryId() + " is deleted outside of an engine command");
        }
        JobEntity current = commandContext.getCurrentJob();
        if (current != null && Objects.equals(current.getId(), job.getId())) {
            return;
        }
        Connection connection = connection(commandContext);
        Optional<InboxEntry> found = repository.findById(connection, configuration.entryId());
        if (found.isEmpty()
                || found.get().state() != InboxState.PENDING
                || !Objects.equals(found.get().jobId(), job.getId())) {
            return;
        }
        InboxEntry entry = found.get();
        LOG.warn(
                "The delivery job {} of the pending inbox entry {} (message '{}', message id {}) was deleted:"
                        + " the entry is dead",
                job.getId(),
                entry.id(),
                entry.messageName(),
                entry.messageId());
        die(
                connection,
                entry,
                DeadReason.JOB_DELETED,
                "The delivery job " + job.getId() + " was deleted while the entry was pending");
    }

    /**
     * The connection of the running command. The inbox writes with plain JDBC on it, which MyBatis does
     * not count as a change of its session; {@link InboxTxSession} (one per command) takes care that a
     * standalone engine commits and rolls the session back with the command. Under Spring or JTA the
     * transaction manager owns the connection and nothing is registered.
     */
    Connection connection(CommandContext commandContext) {
        SqlSession session = commandContext.getDbSqlSession().getSqlSession();
        commandContext.getSession(InboxTxSession.class).register(commandContext, session);
        return session.getConnection();
    }
}
