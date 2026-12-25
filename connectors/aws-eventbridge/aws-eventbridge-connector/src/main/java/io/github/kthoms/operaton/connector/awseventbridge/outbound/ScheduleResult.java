/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/**
 * What the EventBridge Scheduler answered for a created schedule.
 *
 * @param scheduleArn the ARN of the schedule; {@code null} when AWS confirmed the call and the answer did not hold
 *     a plain ARN (the schedule exists, its ARN is unknown)
 */
public record ScheduleResult(String scheduleArn) {}
