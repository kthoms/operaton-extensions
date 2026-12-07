/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import io.github.kthoms.operaton.connector.sms.internal.Json;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandlerConfiguration;
import org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.persistence.entity.MessageEntity;
import org.operaton.bpm.engine.repository.ResourceTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The engine job that sends one message of {@link DeliveryMode#JOB}. {@link #schedule} runs in the transaction of the
 * service task: it stores the message (recipient, sender, text, reference and the name of the provider
 * configuration, never a credential) as a runtime byte array and creates a message job that points at it. The job
 * executor runs the job after the commit and sends the message; a failure is thrown, so the engine retries the job
 * with the plugin's {@code jobRetryTimeCycle} (see {@link SmsJobRetryCommandFactory}) and records a {@code failedJob}
 * incident when the retries are used up. The job deletes the stored message whenever it is deleted: after a
 * successful send, or by an operator.
 *
 * <p>Until its last retry the job belongs to no execution and no process instance (its stored message names the
 * instance in the reference): the end or cancellation of the instance does not delete it (an instance that sends and
 * ends in the same transaction still sends), and process-instance migration does not see it. It carries the process
 * definition, the deployment (so a deployment-aware job executor runs it on nodes of that deployment), the tenant
 * and the plugin's job priority, and it is not exclusive, so a slow provider does not hold up other jobs. Before its
 * last retry {@link SmsJobRetryCommandFactory} binds it to the process instance, so its incident shows there.
 * Stateless apart from its immutable settings; thread-safe.
 */
public final class SmsSendJobHandler implements JobHandler<SmsSendJobHandler.Configuration> {

    /** The job handler type of the send jobs. */
    public static final String TYPE = "sms-send";

    private static final Logger LOG = LoggerFactory.getLogger(SmsSendJobHandler.class);
    private static final int PAYLOAD_VERSION = 1;

    /** The name of the byte arrays that hold the stored messages ({@code ACT_GE_BYTEARRAY.NAME_}). */
    public static final String PAYLOAD_NAME = "sms-send-job";

    /** The id of the stored message of one job. */
    public record Configuration(String payloadId) implements JobHandlerConfiguration {

        public Configuration {
            if (payloadId == null || payloadId.isBlank()) {
                throw new SmsException("An SMS send job without the id of its stored message");
            }
        }

        @Override
        public String toCanonicalString() {
            return payloadId;
        }
    }

    private final Supplier<SmsProviderRegistry> registry;
    private final int retries;
    private final long priority;

    /**
     * @param registry the provider configurations, read when a job runs
     * @param retries the retries of a new job (the first number of the retry cycle)
     * @param priority the priority of a new job
     */
    SmsSendJobHandler(Supplier<SmsProviderRegistry> registry, int retries, long priority) {
        this.registry = Objects.requireNonNull(registry, "registry");
        if (retries < 1) {
            throw new IllegalArgumentException("retries must be at least 1");
        }
        this.retries = retries;
        this.priority = priority;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public Configuration newConfiguration(String canonicalString) {
        return new Configuration(canonicalString);
    }

    /**
     * Stores the message and creates its job in the running command; returns the job id.
     *
     * @param execution the execution of the service task; its process instance owns the job
     * @param config the name of the provider configuration (already resolved)
     */
    String schedule(
            CommandContext commandContext,
            ExecutionEntity execution,
            String config,
            SmsMessage message,
            SmsReference reference) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", PAYLOAD_VERSION);
        payload.put("config", config);
        payload.put("to", message.to());
        payload.put("from", message.from());
        payload.put("text", message.text());
        payload.put("reference", reference.toString());
        ByteArrayEntity stored = new ByteArrayEntity(
                PAYLOAD_NAME, Json.write(payload).getBytes(StandardCharsets.UTF_8), ResourceTypes.RUNTIME);
        stored.setTenantId(execution.getTenantId());
        stored.setRootProcessInstanceId(execution.getRootProcessInstanceId());
        commandContext.getByteArrayManager().insertByteArray(stored);
        if (stored.getId() == null) {
            throw new SmsException("The engine did not assign an id to the stored message of SMS " + reference);
        }

        MessageEntity job = new MessageEntity();
        job.setJobHandlerType(TYPE);
        job.setJobHandlerConfiguration(new Configuration(stored.getId()));
        // no process instance id: migration and instance deletion treat the instance's jobs as its own
        job.setRootProcessInstanceId(execution.getRootProcessInstanceId());
        job.setProcessDefinitionId(execution.getProcessDefinitionId());
        job.setProcessDefinitionKey(execution.getProcessDefinition().getKey());
        job.setDeploymentId(execution.getProcessDefinition().getDeploymentId());
        job.setTenantId(execution.getTenantId());
        job.setPriority(priority);
        job.setExclusive(false);
        job.setRetries(retries);
        commandContext.getJobManager().send(job);
        if (job.getId() == null) {
            throw new SmsException("The engine did not assign an id to the send job of SMS " + reference);
        }
        return job.getId();
    }

    /**
     * The process instance a send job belongs to, read from its stored message; {@code null} when the message is gone.
     */
    static String processInstanceId(CommandContext commandContext, Configuration configuration) {
        ByteArrayEntity stored =
                commandContext.getDbEntityManager().selectById(ByteArrayEntity.class, configuration.payloadId());
        if (stored == null || stored.getBytes() == null) {
            return null;
        }
        return SmsReference.parse(required(payload(configuration, stored), "reference"))
                .processInstanceId();
    }

    private static Map<String, Object> payload(Configuration configuration, ByteArrayEntity stored) {
        Map<String, Object> payload = Json.readObject(new String(stored.getBytes(), StandardCharsets.UTF_8));
        Object version = payload.get("version");
        if (!(version instanceof Number number) || number.intValue() != PAYLOAD_VERSION) {
            throw new SmsException("The stored message " + configuration.payloadId()
                    + " of this SMS send job has the unsupported format version " + version);
        }
        return payload;
    }

    @Override
    public void execute(
            Configuration configuration, ExecutionEntity execution, CommandContext commandContext, String tenantId) {
        ByteArrayEntity stored =
                commandContext.getDbEntityManager().selectById(ByteArrayEntity.class, configuration.payloadId());
        if (stored == null || stored.getBytes() == null) {
            throw new SmsException("The stored message " + configuration.payloadId()
                    + " of this SMS send job does not exist; it was deleted while the job was still scheduled");
        }
        Map<String, Object> payload = payload(configuration, stored);
        SmsReference reference = SmsReference.parse(required(payload, "reference"));
        SmsProviderRegistry.Entry entry = registry.get().entry(required(payload, "config"));
        SmsMessage message = new SmsMessage(
                entry.name(),
                required(payload, "to"),
                (String) payload.get("from"),
                required(payload, "text"),
                reference.statusMessageName());
        SmsSendResult result = entry.provider().send(message, reference);
        LOG.debug(
                "SMS {} to {} accepted by '{}' as {} (job)",
                reference,
                PhoneNumbers.mask(message.to()),
                entry.name(),
                result.messageId());
    }

    /** Deletes the stored message with the job: after its successful execution, or when an operator deletes it. */
    @Override
    public void onDelete(Configuration configuration, JobEntity job) {
        CommandContext commandContext = Context.getCommandContext();
        if (commandContext == null) {
            throw new SmsException("The SMS send job " + job.getId() + " is deleted outside of an engine command");
        }
        commandContext.getByteArrayManager().deleteByteArrayById(configuration.payloadId());
    }

    private static String required(Map<String, Object> payload, String field) {
        if (!(payload.get(field) instanceof String value) || value.isEmpty()) {
            throw new SmsException("The stored message of this SMS send job has no '" + field + "'");
        }
        return value;
    }
}
