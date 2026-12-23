/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import dev.openfeature.sdk.Hook;
import dev.openfeature.sdk.HookContext;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenFeature error hook: the SDK turns every failed evaluation (unknown flag, type mismatch, provider exception,
 * provider not ready) into the default value and keeps the exception to itself. This hook makes the failure visible:
 * one WARN per failed evaluation, with the exception as cause. Stateless and thread-safe.
 */
final class FlagLogHook implements Hook<Object> {

    private static final Logger LOG = LoggerFactory.getLogger(FlagLogHook.class);

    @Override
    public void error(HookContext<Object> context, Exception error, Map<String, Object> hints) {
        LOG.warn(
                "feature-flags: evaluating flag '{}' failed, the default value {} is used: {}",
                context.getFlagKey(),
                context.getDefaultValue(),
                error.toString(),
                error);
    }
}
