/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.connector;

import io.github.kthoms.operaton.connector.pulsar.internal.LongText;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryMode;
import io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Service task delegate that sends a message to Pulsar; the alternative to the {@code pulsar-produce} connector with
 * the same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${pulsarProduce}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="topic">order-confirmed</operaton:inputParameter>
 *     <operaton:inputParameter name="key">${execution.processBusinessKey}</operaton:inputParameter>
 *     <operaton:inputParameter name="value">${confirmation}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * For {@code deliveryMode = IMMEDIATE} the activity gets the local variable {@code sentMessageId}, which output
 * parameters can map out. See {@link ProduceAction} for the parameters.
 *
 * <p>The only text the delegate writes is {@code sentMessageId}: it passes through {@link LongText}, so with a
 * {@code string-variable-limit} below the longest message id text (65 characters) the id is stored as a JSON object
 * value, which needs Spin JSON in the engine. An {@code IMMEDIATE} send is refused before the call when the limit is
 * that low and the engine has no JSON serializer, because a failure to store the id after the broker accepted the
 * message would make every job retry send it again. Thread-safe: immutable apart from the thread-safe sender.
 */
public class PulsarProduceDelegate implements JavaDelegate {

    /**
     * The longest text a send returns: the text form of a message id, {@code ledger:entry:partition[:batch]}
     * (MessageIdImpl.toString and BatchMessageIdImpl.toString in pulsar-client): two longs of at most 20 characters
     * each and two ints of at most 11 characters each, joined by three colons.
     */
    private static final int LONGEST_MESSAGE_ID = 20 + 1 + 20 + 1 + 11 + 1 + 11;

    private final PulsarMessageSender sender;
    private final int stringVariableLimit;

    /** A delegate with the default {@code string-variable-limit} of 2000. */
    public PulsarProduceDelegate(PulsarMessageSender sender) {
        this(sender, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000: 2000 is the width of the
     *     engine's text column on Oracle, 4000 on the other databases; longer text is stored as a JSON object value
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public PulsarProduceDelegate(PulsarMessageSender sender, int stringVariableLimit) {
        this.sender = Objects.requireNonNull(sender, "sender");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : ProduceAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (LONGEST_MESSAGE_ID > stringVariableLimit
                && ProduceAction.deliveryMode(parameters.get(ProduceAction.DELIVERY_MODE)) == DeliveryMode.IMMEDIATE) {
            LongText.requireStorable(
                    configuration,
                    PulsarProduceConnector.ID,
                    "the result holds a message id of up to " + LONGEST_MESSAGE_ID
                            + " characters and the string-variable-limit is only " + stringVariableLimit,
                    LONGEST_MESSAGE_ID);
        }
        ProduceAction.Outcome outcome = ProduceAction.execute(sender, parameters, execution);
        if (outcome.result() != null) {
            execution.setVariableLocal(
                    "sentMessageId", LongText.value(outcome.result().messageId(), stringVariableLimit, configuration));
        }
    }
}
