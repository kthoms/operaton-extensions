/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.spring;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches when at least one {@code operaton.extensions.connector.cloudevents.targets.<name>.*} property is set. */
class TargetsConfiguredCondition extends SpringBootCondition {

    private static final String PREFIX = "operaton.extensions.connector.cloudevents.targets";

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean configured = Binder.get(context.getEnvironment())
                .bind(PREFIX, Bindable.mapOf(String.class, Object.class))
                .isBound();
        return configured
                ? ConditionOutcome.match(PREFIX + " is configured")
                : ConditionOutcome.noMatch(PREFIX + " is not configured");
    }
}
