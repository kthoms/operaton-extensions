/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.delegate;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.internal.LongText;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Params;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryMode;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.PubSubPublishAction;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Publishes a message to a Pub/Sub topic ({@code pubsub-publish}); use as {@code
 * operaton:delegateExpression="${pubsubPublish}"} or {@code operaton:class}. It is the {@link JavaDelegate}
 * alternative to the connector and takes the same parameters, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}, which are local variables of the activity); other local variables are ignored. For
 * {@code deliveryMode = IMMEDIATE} the message id is written as the process variable {@code <resultPrefix>MessageId};
 * the prefix is the parameter {@code resultPrefix}, default {@code pubsub}. After-commit publishes have no result.
 * Parameters: see {@link PubSubPublishAction}.
 *
 * <pre>{@code
 * <serviceTask id="notify" operaton:delegateExpression="${pubsubPublish}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="topic">order-events</operaton:inputParameter>
 *     <operaton:inputParameter name="message">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument constructor
 * finds the connections through the engine that runs the task.
 */
public class PubSubPublishDelegate implements JavaDelegate {

    private static final String RESULT_PREFIX = "resultPrefix";
    private static final String DEFAULT_PREFIX = "pubsub";

    /**
     * The longest result text of a publish: the message id the server assigns
     * (https://cloud.google.com/pubsub/docs/reference/rest/v1/PublishResponse). The documentation states no maximum, so
     * 64 characters is an assumption, not a documented bound. Only {@code IMMEDIATE} publishes return it.
     */
    private static final int LONGEST_RESULT = 64;

    private static final List<String> PARAMETERS = parameters();

    private final GcpConnectionRegistry registry;

    /** Finds the connections through the engine that runs the task. */
    public PubSubPublishDelegate() {
        this.registry = null;
    }

    public PubSubPublishDelegate(GcpConnectionRegistry registry) {
        this.registry = java.util.Objects.requireNonNull(registry, "registry");
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(PubSubPublishAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        GcpConnectionRegistry connections = registry != null ? registry : GcpConnectionRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (limit < LONGEST_RESULT
                && new Params(DEFAULT_PREFIX, parameters)
                                .enumValue("deliveryMode", DeliveryMode.class, DeliveryMode.AFTER_COMMIT)
                        == DeliveryMode.IMMEDIATE) {
            // a message that was published cannot be recalled: a failure to store its id would make every retry publish
            // it again
            LongText.requireStorable(
                    configuration,
                    DEFAULT_PREFIX,
                    "the result holds a message id of up to " + LONGEST_RESULT
                            + " characters and the string-variable-limit is only " + limit,
                    LONGEST_RESULT);
        }
        SendOutcome outcome = PubSubPublishAction.execute(connections, parameters, execution, false);
        if (outcome.result() != null) {
            Object custom = execution.getVariableLocal(RESULT_PREFIX);
            String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
            execution.setVariable(
                    prefix + "MessageId", LongText.value(outcome.result().messageId(), limit, configuration));
        }
    }
}
