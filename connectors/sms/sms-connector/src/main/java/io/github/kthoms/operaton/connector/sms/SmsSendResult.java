/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

/**
 * The provider's answer to an accepted message.
 *
 * @param provider the provider id
 * @param messageId the provider's message id (Twilio {@code sid}, Vonage {@code message-id}, gateway id)
 * @param providerStatus the provider's initial status ({@code queued}, {@code 0}, ...)
 * @param reference the reference the delivery callback is correlated with
 */
public record SmsSendResult(String provider, String messageId, String providerStatus, String reference) {}
