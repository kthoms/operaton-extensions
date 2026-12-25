/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;
import io.github.kthoms.operaton.connector.awskinesis.internal.LongText;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.event.HistoryEventTypes;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Executes the subscription's action for one record. Stateless besides the immutable subscription; thread-safe.
 * A mapped text longer than the {@code string-variable-limit} becomes a JSON object value instead of a string variable
 * (a string variable is stored in at most 2000 characters on Oracle and 4000 on the other databases, so a longer one
 * would fail the engine call and loop the record); the record is never refused for its length, except that an engine
 * without a JSON serializer cannot store such a text: the record is then poison (a {@link MappingException} with the
 * reason), because retrying cannot help.
 * Throws {@link MappingException} when the record does not fit the mapping and the engine's exception when the engine
 * call fails.
 */
class MessageHandler {

    private final InboundSubscription subscription;
    private static final Logger LOG = LoggerFactory.getLogger(MessageHandler.class);

    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final int stringVariableLimit;
    private final ProcessEngineConfigurationImpl configuration;

    /** A handler with the default limit and no engine configuration: a text over the limit is poison. */
    MessageHandler(InboundSubscription subscription, RuntimeService runtimeService, HistoryService historyService) {
        this(subscription, runtimeService, historyService, LongText.DEFAULT_STRING_VARIABLE_LIMIT, null);
    }

    MessageHandler(
            InboundSubscription subscription,
            RuntimeService runtimeService,
            HistoryService historyService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        this.subscription = subscription;
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.configuration = configuration;
        checkEventIdFits(subscription, this.stringVariableLimit);
    }

    /** The longest shard id: 1 to 128 characters (https://docs.aws.amazon.com/kinesis/latest/APIReference/API_Shard.html). */
    static final int MAX_SHARD_ID_LENGTH = 128;

    /** The longest sequence number: {@code 0|([1-9]\d{0,128})}, so 129 digits. */
    static final int MAX_SEQUENCE_NUMBER_LENGTH = 129;

    /**
     * The longest {@link InboundMessage#eventId event id} the subscription can produce: its connection, subscription and
     * stream names are known, the shard id and the sequence number are counted at their longest.
     */
    static int maxEventIdLength(InboundSubscription subscription) {
        String connection = subscription.connection() == null ? "(default)" : subscription.connection();
        return connection.length()
                + subscription.name().length()
                + subscription.stream().length()
                + MAX_SHARD_ID_LENGTH
                + MAX_SEQUENCE_NUMBER_LENGTH
                + 4; // the separators
    }

    /**
     * Refuses, when the consumer is built, a deduplicating start route whose event id could be longer than the
     * string-variable-limit. The id is stored as a plain string variable, not through {@link LongText}: the duplicate
     * check queries it with {@code variableValueEquals}, which no JSON object value matches. A longer id would fail the
     * engine call (the database column) on every delivery of the record.
     *
     * @throws IllegalArgumentException naming the subscription, the longest id and the limit
     */
    static void checkEventIdFits(InboundSubscription subscription, int stringVariableLimit) {
        if (!subscription.deduplicate() || subscription.action() == InboundAction.CORRELATE_MESSAGE) {
            return;
        }
        int longest = maxEventIdLength(subscription);
        if (longest > stringVariableLimit) {
            throw new IllegalArgumentException(("Kinesis subscription '%s': the event id (variable %s: connection,"
                            + " subscription and stream names, shard id and sequence number) can have up to %d"
                            + " characters, more than the string-variable-limit %d; shorten the names or set"
                            + " deduplicate to false")
                    .formatted(
                            subscription.name(), InboundSubscription.EVENT_ID_VARIABLE, longest, stringVariableLimit));
        }
    }

    void handle(InboundMessage message) {
        String businessKey = null;
        if (subscription.businessKey() != null) {
            Object value = subscription.businessKey().extract(message);
            if (value == null) {
                // a missing key must never turn into a correlation or start without it
                throw new MappingException("record %s: the business key (source '%s') has no value"
                        .formatted(message.coordinates(), subscription.businessKey()));
            }
            businessKey = value.toString();
            if (businessKey.length() > InboundSubscription.MAX_BUSINESS_KEY_LENGTH) {
                // the engine's column holds 255 characters: the engine call would fail on every delivery
                throw new MappingException(
                        "record %s: the business key (source '%s') has %d characters, the limit is %d (the engine's"
                                        .formatted(
                                                message.coordinates(),
                                                subscription.businessKey(),
                                                businessKey.length(),
                                                InboundSubscription.MAX_BUSINESS_KEY_LENGTH)
                                + " business key column)");
            }
        }
        Map<String, Object> variables = new HashMap<>();
        subscription.variables().forEach((name, source) -> {
            Object value = storable(message, name, source.extract(message));
            if (value != null) {
                variables.put(name, value);
            }
        });
        switch (subscription.action()) {
            case START_PROCESS -> {
                if (markOrDrop(message, variables)) {
                    start(businessKey, variables);
                }
            }
            case CORRELATE_MESSAGE -> correlate(message, businessKey, variables);
            case START_BY_MESSAGE -> {
                if (markOrDrop(message, variables)) {
                    startByMessage(businessKey, variables);
                }
            }
        }
    }

    /**
     * Fails loudly, when the consumer starts, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every correlated record would fail in the engine on every attempt, with a
     * reason that hides the cause. Builds a correlation builder without executing it.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    void verifyEngine() {
        if (subscription.action() == InboundAction.CORRELATE_MESSAGE) {
            executionsOnly(runtimeService.createMessageCorrelation(subscription.messageName()));
        } else if (subscription.deduplicate() && configuration != null && !historyKeepsVariables(configuration)) {
            LOG.warn(
                    "Kinesis subscription '{}': the engine keeps no variable history in its database (history level"
                            + " none or activity, or the default DB history event handler is off), so the duplicate check finds"
                            + " running instances only: a record delivered again after its instance ended starts a"
                            + " second one",
                    subscription.name());
        }
    }

    /**
     * Whether the engine writes variable history to its database: the default DB history event handler is on and the
     * history level produces variable instance events (not at {@code none} and {@code activity}; a custom level
     * answers for itself).
     */
    private static boolean historyKeepsVariables(ProcessEngineConfigurationImpl configuration) {
        return configuration.isEnableDefaultDbHistoryEventHandler()
                && configuration.getHistoryLevel() != null
                && configuration
                        .getHistoryLevel()
                        .isHistoryEventProduced(HistoryEventTypes.VARIABLE_INSTANCE_CREATE, null);
    }

    /**
     * Whether an instance with this event id exists, running or finished. The runtime variables are asked first (a
     * running instance), then the historic ones (a finished instance). History is not trusted for running instances:
     * with the default DB history handler switched off (for example by a plugin that sends history to Kafka) the
     * history tables stay empty, and at history level NONE or ACTIVITY no variable history is kept; in both cases only running instances are
     * found, and a record redelivered after its instance ended starts a second one (the README states it).
     */
    private boolean duplicate(String id) {
        if (runtimeService
                        .createVariableInstanceQuery()
                        .variableValueEquals(InboundSubscription.EVENT_ID_VARIABLE, id)
                        .count()
                > 0) {
            return true;
        }
        return historyService
                        .createHistoricVariableInstanceQuery()
                        .variableValueEquals(InboundSubscription.EVENT_ID_VARIABLE, id)
                        .count()
                > 0;
    }

    /**
     * Deduplication of the start routes: a record the consumer receives again (it crashed between the engine commit and
     * the checkpoint, or another node took the shard over) must not start a second instance. The instance started for
     * an event carries the record id as the variable {@value InboundSubscription#EVENT_ID_VARIABLE}; a record whose id
     * is found on a running instance, or on a historic one while its history is kept, is dropped.
     *
     * @return {@code true} when the record is new and its id was added to the variables, {@code false} for a duplicate
     */
    private boolean markOrDrop(InboundMessage message, Map<String, Object> variables) {
        if (!subscription.deduplicate()) {
            return true;
        }
        String id = message.eventId(subscription.connection(), subscription.name());
        boolean duplicate = duplicate(id);
        if (duplicate) {
            LOG.info(
                    "Record {} of subscription '{}' was already handled (an instance with its id exists): dropped as a"
                            + " duplicate",
                    message.coordinates(),
                    subscription.name());
            return false;
        }
        variables.put(InboundSubscription.EVENT_ID_VARIABLE, id);
        return true;
    }

    /** The value to hand to the engine: a text over the limit as a JSON object value (the one chokepoint). */
    private Object storable(InboundMessage message, String variable, Object value) {
        try {
            return LongText.value(value, stringVariableLimit, configuration);
        } catch (AwsKinesisException e) {
            throw new MappingException(
                    "record %s: variable '%s' cannot be stored: %s"
                            .formatted(message.coordinates(), variable, e.getMessage()),
                    e);
        }
    }

    private void start(String businessKey, Map<String, Object> variables) {
        ProcessInstantiationBuilder builder =
                runtimeService.createProcessInstanceByKey(subscription.processDefinitionKey());
        if (subscription.tenantId() != null) {
            builder.processDefinitionTenantId(subscription.tenantId());
        }
        if (businessKey != null) {
            builder.businessKey(businessKey);
        }
        builder.setVariables(variables).execute();
    }

    private void startByMessage(String businessKey, Map<String, Object> variables) {
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(subscription.messageName());
        if (subscription.tenantId() != null) {
            builder.tenantId(subscription.tenantId());
        }
        if (businessKey != null) {
            builder.processInstanceBusinessKey(businessKey);
        }
        builder.setVariables(variables).correlateStartMessage();
    }

    private void correlate(InboundMessage message, String businessKey, Map<String, Object> variables) {
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(subscription.messageName());
        if (subscription.tenantId() != null) {
            builder.tenantId(subscription.tenantId());
        }
        if (businessKey != null) {
            builder.processInstanceBusinessKey(businessKey);
        }
        subscription.correlationKeys().forEach((name, source) -> {
            Object value = source.extract(message);
            if (value == null) {
                throw new MappingException("record %s: correlation key '%s' (source '%s') has no value"
                        .formatted(message.coordinates(), name, source));
            }
            if (value instanceof String text && text.length() > stringVariableLimit) {
                // a text that long is stored as a JSON object value, which no string equals, so the correlation could
                // never match and would fail on every delivery
                throw new MappingException(
                        "record %s: correlation key '%s' has %d characters, the limit is %d (string-variable-limit)"
                                .formatted(message.coordinates(), name, text.length(), stringVariableLimit));
            }
            builder.processInstanceVariableEquals(name, value);
        });
        // A correlating subscription must only ever reach a waiting instance. Without this the engine falls back to a
        // message START event of the same name when no execution matches, and a subscription that promises "correlate"
        // would start a process.
        executionsOnly(builder);
        builder.setVariables(variables).correlate();
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has had it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which correlating subscriptions need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }
}
