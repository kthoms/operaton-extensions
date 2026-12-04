/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

import java.time.Duration;

/**
 * Remembers which deliveries were already received, so that a sender's retry does not start a process twice. A
 * delivery is identified by the route and its idempotency key.
 *
 * <p>Protocol: {@link #claim} before the engine call (atomic: of concurrent claims of one key exactly one wins), then
 * {@link #complete} when the engine call succeeded, or {@link #release} when it failed, so that the sender's retry is
 * processed. A claim that is neither completed nor released (the JVM died in between) expires after the processing
 * timeout. Implementations are thread-safe and throw {@link IdempotencyStoreException} when they cannot decide.
 *
 * <p>A claim is owned: {@link #claim} hands the winner a token and {@link #release} frees only the processing claim
 * that carries it. A claim that expired and was won again by a later delivery, or that was completed, is therefore
 * never freed by the late failure of an earlier delivery.
 */
public interface IdempotencyStore {

    /**
     * Tries to claim a delivery.
     *
     * @param route the route id
     * @param key the idempotency key, 1-255 characters
     * @param processingTimeout how long the claim holds if neither completed nor released
     * @return {@link IdempotencyClaim#acquired() acquired} for the first claimant, otherwise the earlier outcome
     */
    IdempotencyClaim claim(String route, String key, Duration processingTimeout);

    /**
     * Records that the delivery was processed and remembers the key for {@code ttl}.
     *
     * @param result what the first delivery produced (the process instance id), returned to duplicates; up to 255
     *     characters
     */
    void complete(String route, String key, String result, Duration ttl);

    /**
     * Forgets a claim whose processing failed, so that the next delivery of the key is processed. Frees only the
     * unfinished claim that {@code token} identifies: a completed key, or a claim that another delivery owns by now
     * (this one expired), is left alone.
     *
     * @param token the {@link IdempotencyClaim#token() token} of the winning claim
     */
    void release(String route, String key, String token);
}
