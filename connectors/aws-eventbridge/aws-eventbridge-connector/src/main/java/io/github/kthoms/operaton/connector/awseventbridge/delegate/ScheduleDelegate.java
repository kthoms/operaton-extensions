/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.delegate;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeRegistry;
import io.github.kthoms.operaton.connector.awseventbridge.internal.LongText;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates a one-off schedule ({@code eventbridge-schedule}); use as {@code
 * operaton:delegateExpression=""} or {@code operaton:class}. Parameters: {@link ScheduleAction}.
 * For {@code deliveryMode = IMMEDIATE} the variable {@code <prefix>ScheduleArn} holds the ARN of the schedule; it stays
 * unset when AWS confirmed the schedule without a plain ARN.
 */
public class ScheduleDelegate extends AbstractOutboundDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(ScheduleDelegate.class);
    private static final List<String> PARAMETERS = parameters();

    /** The longest result text: an ARN of at most 512 characters (longer ones are not stored). */
    private static final int LONGEST_RESULT = 512;

    /** Finds the settings through the engine that runs the task. */
    public ScheduleDelegate() {
        super(ScheduleAction.ID, PARAMETERS, "eventbridge", null);
    }

    public ScheduleDelegate(AwsEventbridgeRegistry registry) {
        super(ScheduleAction.ID, PARAMETERS, "eventbridge", Objects.requireNonNull(registry, "registry"));
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(ScheduleAction.PARAMETERS);
        names.add("resultPrefix");
        return List.copyOf(names);
    }

    @Override
    int longestResult() {
        return LONGEST_RESULT;
    }

    @Override
    void run(
            AwsEventbridgeRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            String prefix) {
        ScheduleOutcome outcome = ScheduleAction.execute(registry, parameters, false);
        if (outcome.result() == null) {
            return;
        }
        String arn = outcome.result().scheduleArn();
        if (arn == null) {
            LOG.warn(
                    "{}: AWS created the schedule but returned no plain ARN: '{}ScheduleArn' stays unset",
                    ScheduleAction.ID,
                    prefix);
            return;
        }
        int limit = registry.stringVariableLimit();
        setResult(
                execution,
                prefix + "ScheduleArn",
                () -> LongText.textValue(arn, limit, Context.getProcessEngineConfiguration()));
    }
}
