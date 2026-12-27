/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import dev.openfeature.sdk.Hook;
import dev.openfeature.sdk.HookContext;
import dev.openfeature.sdk.exceptions.OpenFeatureError;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenFeature error hook: the SDK turns every failed evaluation (unknown flag, type mismatch, provider exception,
 * provider not ready) into the default value and keeps the exception to itself. This hook makes the failure visible:
 * one WARN per failed evaluation with the flag key, the error code and the cause's class and message (never the default
 * value or any variable value), and the stack trace at DEBUG. Stateless and thread-safe.
 */
final class FlagLogHook implements Hook<Object> {

    private static final Logger LOG = LoggerFactory.getLogger(FlagLogHook.class);

    @Override
    public void error(HookContext<Object> context, Exception error, Map<String, Object> hints) {
        // No default value in the message: it may come from a process variable (flag('rollout', defaults)) and
        // carry personal data. The exception text is the provider's own; the stack trace is for DEBUG.
        String code = error instanceof OpenFeatureError feature
                ? feature.getErrorCode().name()
                : "GENERAL";
        LOG.warn(
                "feature-flags: evaluating flag '{}' failed, the default value is used: error code {}, cause {}: {}",
                context.getFlagKey(),
                code,
                error.getClass().getName(),
                error.getMessage());
        if (LOG.isDebugEnabled()) {
            LOG.debug("feature-flags: stack trace of the failed evaluation of flag '{}'", context.getFlagKey(), error);
        }
    }
}
