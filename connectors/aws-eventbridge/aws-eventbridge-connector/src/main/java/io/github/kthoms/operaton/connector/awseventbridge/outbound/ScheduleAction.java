/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeConfig;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeRegistry;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Params;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Values;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Turns the parameters of an {@code eventbridge-schedule} call into a one-off schedule of the EventBridge Scheduler and
 * creates it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code name}</td><td>required: 1 to 64 characters of letters, digits, {@code .}, {@code -}, {@code _};
 *       unique in its group</td></tr>
 *   <tr><td>{@code group}</td><td>schedule group; default: the account's default group</td></tr>
 *   <tr><td>{@code at}</td><td>required: Instant, Date or ISO-8601 text with an offset; resolution one second</td></tr>
 *   <tr><td>{@code targetArn}</td><td>required: the ARN of what is invoked (SQS queue, SNS topic, Lambda function,
 *       event bus, ...)</td></tr>
 *   <tr><td>{@code roleArn}</td><td>required: the ARN of the IAM role the Scheduler assumes to invoke the target</td></tr>
 *   <tr><td>{@code input}</td><td>the JSON object passed to the target: text, a map or a Spin JSON value; optional</td></tr>
 *   <tr><td>{@code description}</td><td>optional, at most 512 characters</td></tr>
 *   <tr><td>{@code actionAfterCompletion}</td><td>{@code DELETE} (default) or {@code NONE}</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 * </table>
 */
public final class ScheduleAction {

    public static final String ID = "eventbridge-schedule";

    public static final String NAME = "name";
    public static final String GROUP = "group";
    public static final String AT = "at";
    public static final String TARGET_ARN = "targetArn";
    public static final String ROLE_ARN = "roleArn";
    public static final String INPUT = "input";
    public static final String DESCRIPTION = "description";
    public static final String ACTION_AFTER_COMPLETION = "actionAfterCompletion";
    public static final String DELIVERY_MODE = "deliveryMode";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS =
            List.of(NAME, GROUP, AT, TARGET_ARN, ROLE_ARN, INPUT, DESCRIPTION, ACTION_AFTER_COMPLETION, DELIVERY_MODE);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private ScheduleAction() {}

    /**
     * Builds and creates (or registers for after the commit) the schedule.
     *
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate)
     * @throws AwsEventbridgeException for a missing or malformed parameter, or a failed {@link DeliveryMode#IMMEDIATE}
     *     call (an {@link AwsDeliveryException})
     */
    public static ScheduleOutcome execute(
            AwsEventbridgeRegistry registry, Map<String, Object> parameters, boolean strict) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        ScheduleSpec spec = buildSpec(registry, params);
        if (mode == DeliveryMode.AFTER_COMMIT) {
            registry.sender().sendAfterCommit(spec);
            return new ScheduleOutcome(mode, null);
        }
        return new ScheduleOutcome(mode, registry.sender().scheduleNow(spec));
    }

    /** Builds the schedule without creating it. */
    public static ScheduleSpec buildSpec(AwsEventbridgeRegistry registry, Params params) {
        Limits limits = Limits.of(registry.config());
        String input = Values.toText(INPUT, params.raw(INPUT));
        AwsEventbridgeConfig config = registry.config();
        String targetArn = params.requiredText(TARGET_ARN);
        String roleArn = params.requiredText(ROLE_ARN);
        // the values are never echoed: they are input, and what they are allowed to be is configuration
        if (!config.isTargetArnAllowed(targetArn)) {
            throw new AwsEventbridgeException(ID + ": the target ARN is not allowed by allowed-target-arn-patterns");
        }
        if (!config.isRoleArnAllowed(roleArn)) {
            throw new AwsEventbridgeException(ID + ": the role ARN is not on allowed-role-arns");
        }
        return ScheduleSpec.of(
                params.requiredText(NAME),
                params.text(GROUP),
                params.instant(AT),
                targetArn,
                roleArn,
                input == null || input.isBlank() ? null : input,
                params.text(DESCRIPTION),
                params.enumValue(
                        ACTION_AFTER_COMPLETION,
                        ScheduleSpec.AfterCompletion.class,
                        ScheduleSpec.AfterCompletion.DELETE),
                limits);
    }
}
