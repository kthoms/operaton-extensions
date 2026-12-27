/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import io.github.kthoms.operaton.connector.pushnotifications.CallBudget;
import io.github.kthoms.operaton.connector.pushnotifications.PushMessage;
import io.github.kthoms.operaton.connector.pushnotifications.TokenResult;

/** One configured push provider account. Implementations are thread-safe. */
public interface PushProvider {

    /** The provider id: {@code fcm} or {@code apns}. */
    String id();

    /**
     * Checks the message against the provider's limits before anything is sent.
     *
     * @throws io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException when it can not be sent
     */
    void validate(PushMessage message);

    /**
     * Sends the message to one device token.
     *
     * @param message the message; its {@link PushMessage#collapseKey()}, when set, goes to the provider as is
     * @return {@link TokenResult.Status#SENT} or {@link TokenResult.Status#INVALID_TOKEN}
     * @throws io.github.kthoms.operaton.connector.pushnotifications.PushSendException for every other failure: an
     *     authentication or payload error, a rate limit or server error that outlasted the retries, a timeout
     */
    TokenResult send(PushMessage message, String token, CallBudget budget);
}
