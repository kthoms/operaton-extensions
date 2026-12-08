/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

/** When a message is handed to the provider, relative to the engine transaction of the service task. */
public enum DeliveryMode {
    /**
     * By an engine job (default): the transaction validates the message and creates a job of type {@value
     * SmsSendJobHandler#TYPE}; the job executor sends it after the commit. Nothing is sent when the transaction
     * rolls back, a crash after the commit leaves the job to the job executor, and a failed send is retried with
     * the plugin's {@code jobRetryTimeCycle} and ends in a {@code failedJob} incident. At least once: a crash
     * between the provider's answer and the job's commit sends the message again.
     */
    JOB,
    /**
     * Inside the transaction: a failed send throws, so the job (with {@code asyncBefore}) is retried and ends in an
     * incident. A rollback after a successful send cannot recall the message.
     */
    IMMEDIATE
}
