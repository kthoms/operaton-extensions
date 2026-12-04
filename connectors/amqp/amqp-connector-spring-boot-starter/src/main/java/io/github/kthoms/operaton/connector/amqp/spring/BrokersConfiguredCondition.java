/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.spring;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches when at least one {@code operaton.extensions.connector.amqp.brokers.<name>.*} property is set. */
class BrokersConfiguredCondition extends SpringBootCondition {

    private static final String PREFIX = "operaton.extensions.connector.amqp.brokers";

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
