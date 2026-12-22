/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends a message for the process instance of a service task, by an engine job or inside the engine transaction.
 * Stateless apart from the registry it reads, so safe under the job executor.
 *
 * <p>In both modes the message is validated in the transaction (invalid input, provider limits included, fails the
 * task before anything is sent or queued), and when the configuration has a {@code callback-url} the reference is
 * stored in the process variable {@link SmsReference#awaitedVariable()}, which the callback handler requires for the
 * correlation. {@link DeliveryMode#JOB} then creates a send job ({@link SmsSendJobHandler}); {@link
 * DeliveryMode#IMMEDIATE} calls the provider at once.
 */
public final class SmsSender {

    private static final Logger LOG = LoggerFactory.getLogger(SmsSender.class);

    /** {@code <processInstanceId>:<statusMessageName>:<nonce>}: 64 + 1 + 30 + 1 + 16 characters at most. */
    private static final int MAX_REFERENCE_LENGTH = 112;

    private static final int TWILIO_SID_LENGTH = 34;
    private static final int ASSUMED_VONAGE_ID_LENGTH = 64;
    private static final int ASSUMED_GATEWAY_TEXT_LENGTH = 255;

    private final SmsProviderRegistry registry;

    public SmsSender(SmsProviderRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * What happened to a message.
     *
     * @param config the provider configuration used
     * @param provider the provider id
     * @param reference the reference the delivery callbacks are correlated with
     * @param deliveryMode when it is sent
     * @param result the provider's answer; {@code null} for {@link DeliveryMode#JOB}, which sends later
     */
    public record Dispatch(
            String config, String provider, String reference, DeliveryMode deliveryMode, SmsSendResult result) {

        /** The dispatch as result values: reference, provider, config, deliveryMode, messageId, providerStatus. */
        public Map<String, Object> toMap() {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("reference", reference);
            values.put("provider", provider);
            values.put("config", config);
            values.put("deliveryMode", deliveryMode.name());
            // null until the provider was called: JOB sends later, its id arrives with the callback
            values.put("messageId", result == null ? null : result.messageId());
            values.put("providerStatus", result == null ? null : result.providerStatus());
            return values;
        }
    }

    /**
     * Sends {@code message} for the process instance of {@code execution} in {@code mode}. Must run inside the
     * engine command that executes the service task.
     *
     * @throws SmsException for invalid input or when no engine command is active; {@link SmsSendException} for a
     *     failed {@link DeliveryMode#IMMEDIATE} send
     */
    public Dispatch send(SmsMessage message, DeliveryMode mode, DelegateExecution execution) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(execution, "execution");
        SmsProviderRegistry.Entry entry = registry.entry(message.config());
        SmsMessage resolved = message.from() != null
                ? message
                : message.withFrom(entry.config().getFrom());
        if (resolved.from() == null
                && !SmsProviderConfig.TWILIO.equals(entry.provider().id())) {
            throw new SmsException("No sender: set the 'from' parameter or 'from' of SMS provider configuration '"
                    + entry.name() + "'");
        }
        SmsReference reference = SmsReference.create(execution.getProcessInstanceId(), message.statusMessageName());
        entry.provider().validate(resolved, reference);
        CommandContext commandContext = commandContext(reference);
        if (entry.config().getCallbackUrl() != null) {
            // a correlation key: the callback handler finds the instance with processInstanceVariableEquals, which
            // compares String variables only, so it can not be stored as a JSON object value when it is long. It
            // is at most 112 characters; refuse a limit it does not fit before anything is sent or queued.
            int limit = registry.stringVariableLimit();
            if (reference.toString().length() > limit) {
                throw new SmsException("The SMS reference " + reference + " has "
                        + reference.toString().length()
                        + " characters, more than the string-variable-limit of " + limit + ". The reference is the"
                        + " correlation key of the delivery status and must be a String variable: raise"
                        + " string-variable-limit to at least "
                        + reference.toString().length() + " (at most "
                        + SmsProviderRegistry.MAX_STRING_VARIABLE_LIMIT + "), or remove callback-url from '"
                        + entry.name() + "'");
            }
            execution.getProcessInstance().setVariableLocal(reference.awaitedVariable(), reference.toString());
        }

        if (mode == DeliveryMode.IMMEDIATE) {
            SmsSendResult result = entry.provider().send(resolved, reference);
            LOG.debug(
                    "SMS {} to {} accepted by '{}' as {}",
                    reference,
                    PhoneNumbers.mask(resolved.to()),
                    entry.name(),
                    result.messageId());
            return new Dispatch(entry.name(), entry.provider().id(), reference.toString(), mode, result);
        }

        if (!(execution instanceof ExecutionEntity executionEntity)) {
            throw new SmsException("Cannot queue SMS " + reference + ": the execution is not an engine execution ("
                    + execution.getClass().getName() + ")");
        }
        JobHandler<?> handler =
                commandContext.getProcessEngineConfiguration().getJobHandlers().get(SmsSendJobHandler.TYPE);
        if (!(handler instanceof SmsSendJobHandler jobHandler)) {
            throw new SmsException("Cannot queue SMS " + reference + ": the SmsConnectorPlugin is not registered with"
                    + " this process engine, so it has no '" + SmsSendJobHandler.TYPE + "' job handler");
        }
        String jobId = jobHandler.schedule(commandContext, executionEntity, entry.name(), resolved, reference);
        LOG.debug(
                "SMS {} to {} via '{}' queued as job {}",
                reference,
                PhoneNumbers.mask(resolved.to()),
                entry.name(),
                jobId);
        return new Dispatch(entry.name(), entry.provider().id(), reference.toString(), mode, null);
    }

    private static CommandContext commandContext(SmsReference reference) {
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            // Operaton 2.2 throws when no command is active; earlier versions return null
            throw new SmsException("Cannot send SMS " + reference + ": no engine command is active", e);
        }
        if (commandContext == null) {
            throw new SmsException("Cannot send SMS " + reference + ": no engine command is active");
        }
        return commandContext;
    }

    /**
     * The length of the longest result text of a send, known before the call: the reference (at most 112
     * characters), the configuration name and provider id, and with {@code IMMEDIATE} the message id and status the
     * provider answers with. The answer is not checked by the provider classes: a Twilio SID has 34 characters, a
     * Vonage message id is assumed to fit {@value #ASSUMED_VONAGE_ID_LENGTH} (its 17 character example), the id and
     * status of an HTTP gateway, which the operator's gateway defines, {@value #ASSUMED_GATEWAY_TEXT_LENGTH}.
     * An unknown provider id fails with an {@link IllegalStateException}: no bound is assumed for it.
     * The delegate and the connector refuse a send before the call when this exceeds the string-variable-limit
     * and the result cannot be stored.
     */
    public static int longestResultText(SmsProviderRegistry.Entry entry, DeliveryMode mode) {
        int longest = Math.max(
                MAX_REFERENCE_LENGTH,
                Math.max(entry.name().length(), entry.provider().id().length()));
        if (mode == DeliveryMode.IMMEDIATE) {
            longest = Math.max(
                    longest,
                    switch (entry.provider().id()) {
                        case SmsProviderConfig.TWILIO -> TWILIO_SID_LENGTH;
                        case SmsProviderConfig.VONAGE -> ASSUMED_VONAGE_ID_LENGTH;
                        case SmsProviderConfig.HTTP -> ASSUMED_GATEWAY_TEXT_LENGTH;
                        default ->
                            throw new IllegalStateException("Unknown SMS provider id '"
                                    + entry.provider().id() + "' of configuration '" + entry.name()
                                    + "': its result text bound is not known, add it to SmsSender.longestResultText");
                    });
        }
        return longest;
    }
}
