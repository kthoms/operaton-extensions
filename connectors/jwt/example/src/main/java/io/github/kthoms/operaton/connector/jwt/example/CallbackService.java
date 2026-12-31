/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/**
 * Receives a payment callback of the partner: the signed token is all the process gets, so nothing
 * the partner claims is trusted before the {@code jwt-verify} task has checked the signature against
 * the partner's JWK set. In a real application a webhook controller calls this with the bearer token
 * of the request; in the example the integration test does (or the REST API, see the README).
 */
@Service
public class CallbackService {

    private final RuntimeService runtimeService;

    public CallbackService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** @return the id of the started process instance */
    public String receive(String callbackToken) {
        return runtimeService
                .startProcessInstanceByKey("partner-callback", Map.of("callbackToken", callbackToken))
                .getId();
    }
}
