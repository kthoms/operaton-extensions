/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * A one-off schedule of the EventBridge Scheduler: invokes the target once at a point in time. Checked when created, so
 * a bad call fails when the task runs. Immutable.
 */
public final class ScheduleSpec implements Outbound {

    /** What happens to the schedule once it has run. */
    public enum AfterCompletion {
        /** The schedule is deleted by the Scheduler (default): no stale schedules. */
        DELETE,
        /** The schedule stays, disabled. */
        NONE
    }

    private static final Pattern NAME = Pattern.compile("[0-9A-Za-z._-]{1,64}");
    private static final DateTimeFormatter AT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);

    private final String name;
    private final String group;
    private final Instant at;
    private final String targetArn;
    private final String roleArn;
    private final String input;
    private final String description;
    private final AfterCompletion afterCompletion;

    private ScheduleSpec(
            String name,
            String group,
            Instant at,
            String targetArn,
            String roleArn,
            String input,
            String description,
            AfterCompletion afterCompletion) {
        this.name = name;
        this.group = group;
        this.at = at;
        this.targetArn = targetArn;
        this.roleArn = roleArn;
        this.input = input;
        this.description = description;
        this.afterCompletion = afterCompletion;
    }

    /**
     * Checks the parts and creates the spec.
     *
     * @param group the schedule group, {@code null} for the default group
     * @param at when the target is invoked, to the second (UTC)
     * @param input the JSON object text passed to the target, {@code null} for the default input
     * @param description optional, at most 512 characters
     * @throws AwsEventbridgeException for a part that is missing or malformed; the message names the part, never its value
     */
    public static ScheduleSpec of(
            String name,
            String group,
            Instant at,
            String targetArn,
            String roleArn,
            String input,
            String description,
            AfterCompletion afterCompletion,
            Limits limits) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new AwsEventbridgeException(
                    "the schedule name must be 1 to 64 characters of letters, digits, '.', '-' and '_'");
        }
        if (group != null && !NAME.matcher(group).matches()) {
            throw new AwsEventbridgeException(
                    "the schedule group must be 1 to 64 characters of letters, digits, '.', '-' and '_'");
        }
        if (at == null) {
            throw new AwsEventbridgeException("a schedule needs a time ('at')");
        }
        requireArn(targetArn, "target ARN");
        requireArn(roleArn, "role ARN");
        if (input != null) {
            if (input.getBytes(StandardCharsets.UTF_8).length > limits.maxScheduleInputBytes()) {
                throw new AwsEventbridgeException("the schedule input is longer than " + limits.maxScheduleInputBytes()
                        + " bytes (max-schedule-input-bytes)");
            }
            Json.requireObject(input, limits.maxDepth(), "the schedule input");
        }
        if (description != null && description.length() > 512) {
            throw new AwsEventbridgeException("the schedule description is longer than 512 characters");
        }
        return new ScheduleSpec(
                name,
                group,
                at.truncatedTo(ChronoUnit.SECONDS),
                targetArn,
                roleArn,
                input,
                description,
                afterCompletion == null ? AfterCompletion.DELETE : afterCompletion);
    }

    private static void requireArn(String arn, String what) {
        if (arn == null
                || !arn.startsWith("arn:")
                || arn.length() > 1600
                || arn.chars().anyMatch(Character::isWhitespace)) {
            throw new AwsEventbridgeException("the " + what + " must be an ARN");
        }
    }

    public String name() {
        return name;
    }

    /** The schedule group, {@code null} for the default group. */
    public String group() {
        return group;
    }

    public Instant at() {
        return at;
    }

    public String targetArn() {
        return targetArn;
    }

    public String roleArn() {
        return roleArn;
    }

    /** The input of the target, {@code null} for the default input. */
    public String input() {
        return input;
    }

    /** The optional description of the schedule, {@code null} when none. */
    public String scheduleDescription() {
        return description;
    }

    public AfterCompletion afterCompletion() {
        return afterCompletion;
    }

    /** The schedule expression of a one-time schedule, evaluated in UTC: {@code at(yyyy-MM-ddTHH:mm:ss)}. */
    public String expression() {
        return "at(" + AT.format(at) + ")";
    }

    /**
     * The idempotency token of the create call, derived from every part of the schedule: a repeated call with the same
     * parts carries the same token, so AWS treats it as the same request (documented behaviour of
     * {@code ClientToken} of {@code CreateSchedule}).
     */
    public String clientToken() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String joined = String.join(
                    "\u0000",
                    name,
                    String.valueOf(group),
                    expression(),
                    targetArn,
                    roleArn,
                    String.valueOf(input),
                    String.valueOf(description),
                    afterCompletion.name());
            byte[] hash = digest.digest(joined.getBytes(StandardCharsets.UTF_8));
            return "operaton-" + Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available in this JVM", e);
        }
    }

    @Override
    public String description() {
        return "Schedule creation";
    }

    @Override
    public String logSummary() {
        return "Schedule '" + Remote.shown(name) + "' in group '" + Remote.shown(group) + "' at " + at;
    }

    @Override
    public String toString() {
        return "ScheduleSpec[" + expression() + "]";
    }
}
