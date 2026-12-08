/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.provider;

import io.github.kthoms.operaton.connector.sms.DeliveryReport;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsReference;
import io.github.kthoms.operaton.connector.sms.SmsSendResult;
import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;

/**
 * One configured provider account: sends messages and verifies and reads its delivery-status
 * callbacks. Implementations are thread-safe.
 */
public interface SmsProvider {

    /** The provider id: {@code twilio}, {@code vonage} or {@code http}. */
    String id();

    /**
     * Checks the provider-specific limits of a message before it is sent or queued, so invalid input fails the
     * engine transaction instead of a later send.
     *
     * @throws io.github.kthoms.operaton.connector.sms.SmsException when the provider would refuse the message
     */
    void validate(SmsMessage message, SmsReference reference);

    /**
     * Hands a message to the provider and returns once it accepted it.
     *
     * @param message the message; its {@code from} is already resolved
     * @param reference the reference echoed by the delivery callbacks
     * @throws io.github.kthoms.operaton.connector.sms.SmsSendException when the provider did not accept it
     */
    SmsSendResult send(SmsMessage message, SmsReference reference);

    /**
     * Verifies a delivery-status callback and reads it.
     *
     * @throws io.github.kthoms.operaton.connector.sms.callback.CallbackRejectedException when the signature is
     *     missing or wrong, or the callback cannot be read
     */
    DeliveryReport parseCallback(CallbackRequest request);
}
